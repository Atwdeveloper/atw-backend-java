package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.kyc.application.AadhaarKycPort;
import in.anytimework.atwbackend.kyc.application.AadhaarVerifiedDetails;
import in.anytimework.atwbackend.masterdata.application.lookup.CitySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import in.anytimework.atwbackend.notification.application.NotificationService;
import in.anytimework.atwbackend.partner.domain.PartnerAadhaarVerification;
import in.anytimework.atwbackend.partner.domain.PartnerAadhaarVerificationRepository;
import in.anytimework.atwbackend.partner.domain.PartnerAadhaarVerificationStatus;
import in.anytimework.atwbackend.partner.domain.PartnerGender;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerMobileOtp;
import in.anytimework.atwbackend.partner.domain.PartnerMobileOtpRepository;
import in.anytimework.atwbackend.partner.domain.PartnerOtpPurpose;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.security.PartnerIdentityNumberHasher;
import in.anytimework.atwbackend.shared.security.RateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests (no Spring, no database, no network) for {@link PartnerIntakeService}, the "add a partner through
 * Aadhaar e-KYC" wizard. The SMS code hashing is real (BCrypt), so "the right code works, a wrong one does not"
 * is tested for real. What needs a database - row locks, single use under concurrency, encryption at rest,
 * CHECK constraints - is proven in {@code PartnerIntakeIntegrationTest}.
 */
class PartnerIntakeServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** 23 Dec 2026, 12:00 IST. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-23T06:30:00Z"), IST);
    private static final Instant NOW = CLOCK.instant();
    private static final UUID OTP_ID = UUID.randomUUID();
    private static final UUID VERIFICATION_ID = UUID.randomUUID();
    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final String MOBILE = "9876543210";
    private static final String AADHAAR = "234567890123";
    private static final String IP = "203.0.113.7";
    private static final Pattern SMS_TEXT =
            Pattern.compile("^Your Anytime Work verification code is (\\d{6})\\. It expires in 10 minutes\\.$");

    private final PartnerMobileOtpRepository mobileOtps = mock(PartnerMobileOtpRepository.class);
    private final PartnerAadhaarVerificationRepository verifications = mock(PartnerAadhaarVerificationRepository.class);
    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerKycRepository kycs = mock(PartnerKycRepository.class);
    private final PartnerService partnerService = mock(PartnerService.class);
    private final PartnerIdentityNumberHasher hasher = mock(PartnerIdentityNumberHasher.class);
    private final AadhaarKycPort aadhaarKycPort = mock(AadhaarKycPort.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final GeographyLookupService geography = mock(GeographyLookupService.class);
    private final RateLimiter rateLimiter = mock(RateLimiter.class);
    /** Strength 4 = the fastest BCrypt; production uses the app's PasswordEncoder bean. */
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    private PartnerIntakeService service() {
        return new PartnerIntakeService(mobileOtps, verifications, partners, kycs, partnerService, hasher,
                aadhaarKycPort, notifications, geography, rateLimiter, passwordEncoder, CLOCK);
    }

    @BeforeEach
    void setUp() {
        when(rateLimiter.allow(anyString(), anyInt(), any(Duration.class))).thenReturn(true);
        when(hasher.hash(AADHAAR)).thenReturn("aadhaar-hash");
        when(mobileOtps.save(any(PartnerMobileOtp.class))).thenAnswer(inv -> withId(inv.getArgument(0), OTP_ID));
        when(verifications.save(any(PartnerAadhaarVerification.class)))
                .thenAnswer(inv -> withId(inv.getArgument(0), VERIFICATION_ID));
    }

    private static <T> T withId(T entity, UUID id) {
        if (ReflectionTestUtils.getField(entity, "id") == null) {
            ReflectionTestUtils.setField(entity, "id", id);
        }
        return entity;
    }

    // ---- step 1: send the SMS code -----------------------------------------------------------------

    @Test
    void sendMobileOtp_savesOnlyAHashOfTheCode_beforeTextingIt_inTheWorkerTemplate() {
        PartnerMobileOtpChallengeView challenge = service().sendMobileOtp(MOBILE, IP);

        ArgumentCaptor<PartnerMobileOtp> saved = ArgumentCaptor.forClass(PartnerMobileOtp.class);
        ArgumentCaptor<String> sms = ArgumentCaptor.forClass(String.class);
        InOrder order = inOrder(mobileOtps, notifications);
        order.verify(mobileOtps).save(saved.capture());
        order.verify(notifications).sendSms(eq(MOBILE), sms.capture());

        Matcher text = SMS_TEXT.matcher(sms.getValue());
        assertThat(text.matches()).as("SMS text must match the one registered (DLT) template").isTrue();
        String code = text.group(1);
        PartnerMobileOtp otp = saved.getValue();
        assertThat(otp.getPurpose()).isEqualTo(PartnerOtpPurpose.INTAKE);
        assertThat(otp.getMobileNumber()).isEqualTo(MOBILE);
        assertThat(otp.getCodeHash()).isNotEqualTo(code);
        assertThat(passwordEncoder.matches(code, otp.getCodeHash())).isTrue();
        assertThat(otp.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(challenge.otpId()).isEqualTo(OTP_ID);
        assertThat(challenge.expiresInSeconds()).isEqualTo(600);
    }

    @Test
    void sendMobileOtp_numberOfAPartnerWhoIsNotTerminated_isConflict_andNoSmsIsSent() {
        when(partners.existsByMobileNumberAndStatusNot(MOBILE, PartnerStatus.TERMINATED)).thenReturn(true);

        assertThatThrownBy(() -> service().sendMobileOtp(MOBILE, IP)).isInstanceOf(ConflictException.class);
        verifyNoInteractions(rateLimiter, notifications);
        verify(mobileOtps, never()).save(any());
    }

    @Test
    void sendMobileOtp_overThePerNumberLimit_isRefused_withoutSending() {
        when(rateLimiter.allow("partner-intake:mobile-send:number:" + MOBILE, 3, Duration.ofMinutes(10)))
                .thenReturn(false);

        assertThatThrownBy(() -> service().sendMobileOtp(MOBILE, IP))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Too many attempts");
        verify(mobileOtps, never()).save(any());
        verifyNoInteractions(notifications);
    }

    @Test
    void sendMobileOtp_overThePerIpLimit_isRefused_withoutSending() {
        when(rateLimiter.allow("partner-intake:mobile-send:ip:" + IP, 10, Duration.ofMinutes(10))).thenReturn(false);

        assertThatThrownBy(() -> service().sendMobileOtp(MOBILE, IP)).isInstanceOf(BusinessRuleException.class);
        verifyNoInteractions(notifications);
    }

    // ---- step 2: verify the SMS code ---------------------------------------------------------------

    private PartnerMobileOtp storedOtp(String code, Instant expiresAt) {
        PartnerMobileOtp otp = withId(new PartnerMobileOtp(PartnerOtpPurpose.INTAKE, MOBILE,
                passwordEncoder.encode(code), expiresAt), OTP_ID);
        when(mobileOtps.findById(OTP_ID)).thenReturn(Optional.of(otp));
        return otp;
    }

    @Test
    void verifyMobileOtp_rightCode_marksItVerified() {
        PartnerMobileOtp otp = storedOtp("482913", NOW.plusSeconds(60));

        service().verifyMobileOtp(OTP_ID, "482913");

        assertThat(otp.isVerified()).isTrue();
        assertThat(otp.getVerifiedAt()).isEqualTo(NOW);
        assertThat(otp.getAttempts()).isEqualTo(1);
        verify(mobileOtps).save(otp);
    }

    @Test
    void verifyMobileOtp_wrongCode_isRejected_butTheAttemptIsSaved() {
        PartnerMobileOtp otp = storedOtp("482913", NOW.plusSeconds(60));

        assertThatThrownBy(() -> service().verifyMobileOtp(OTP_ID, "000000"))
                .isInstanceOf(ValidationException.class).hasMessage(PartnerIntakeService.INVALID_CODE);
        assertThat(otp.isVerified()).isFalse();
        assertThat(otp.getAttempts()).isEqualTo(1);
        verify(mobileOtps).save(otp);
    }

    @Test
    void verifyMobileOtp_afterFiveWrongCodes_evenTheRightCodeIsRefused() {
        PartnerMobileOtp otp = storedOtp("482913", NOW.plusSeconds(60));
        ReflectionTestUtils.setField(otp, "attempts", 5);

        assertThatThrownBy(() -> service().verifyMobileOtp(OTP_ID, "482913"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("request a new code");
        assertThat(otp.isVerified()).isFalse();
        verify(mobileOtps, never()).save(any());
    }

    @Test
    void verifyMobileOtp_expiredCode_isRejected_evenWhenRight() {
        PartnerMobileOtp otp = storedOtp("482913", NOW.minusSeconds(1));

        assertThatThrownBy(() -> service().verifyMobileOtp(OTP_ID, "482913")).isInstanceOf(ValidationException.class);
        assertThat(otp.isVerified()).isFalse();
    }

    /** A retry after a network timeout must not fail, and must not count as another attempt. */
    @Test
    void verifyMobileOtp_alreadyVerified_changesNothing() {
        PartnerMobileOtp otp = storedOtp("482913", NOW.plusSeconds(60));
        otp.markVerified(NOW.minusSeconds(30));

        service().verifyMobileOtp(OTP_ID, "482913");

        assertThat(otp.getVerifiedAt()).isEqualTo(NOW.minusSeconds(30));
        verify(mobileOtps, never()).save(any());
    }

    @Test
    void verifyMobileOtp_alreadyUsedForARegistration_isRejected() {
        PartnerMobileOtp otp = storedOtp("482913", NOW.plusSeconds(60));
        otp.markVerified(NOW.minusSeconds(30));
        otp.markConsumed(NOW.minusSeconds(10), PARTNER_ID);

        assertThatThrownBy(() -> service().verifyMobileOtp(OTP_ID, "482913")).isInstanceOf(ValidationException.class);
    }

    @Test
    void verifyMobileOtp_unknownId_isRejected_withTheSameMessage() {
        when(mobileOtps.findById(OTP_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().verifyMobileOtp(OTP_ID, "482913"))
                .isInstanceOf(ValidationException.class).hasMessage(PartnerIntakeService.INVALID_CODE);
    }

    /** Two submits at the same moment: the loser is retried against the row as the winner left it. */
    @Test
    void verifyMobileOtp_concurrentUpdate_isRetried_againstTheLatestRow() {
        PartnerMobileOtp first = withId(new PartnerMobileOtp(PartnerOtpPurpose.INTAKE, MOBILE,
                passwordEncoder.encode("482913"), NOW.plusSeconds(60)), OTP_ID);
        PartnerMobileOtp latest = withId(new PartnerMobileOtp(PartnerOtpPurpose.INTAKE, MOBILE,
                passwordEncoder.encode("482913"), NOW.plusSeconds(60)), OTP_ID);
        latest.markVerified(NOW);
        when(mobileOtps.findById(OTP_ID)).thenReturn(Optional.of(first), Optional.of(latest));
        when(mobileOtps.save(first)).thenThrow(new ObjectOptimisticLockingFailureException(PartnerMobileOtp.class, OTP_ID));

        service().verifyMobileOtp(OTP_ID, "482913");

        verify(mobileOtps, times(2)).findById(OTP_ID);
    }

    // ---- step 3: send the Aadhaar OTP --------------------------------------------------------------

    @Test
    void sendAadhaarOtp_withoutConsent_isRejected_beforeAnythingElse() {
        assertThatThrownBy(() -> service().sendAadhaarOtp(AADHAAR, false, IP))
                .isInstanceOf(ValidationException.class).hasMessageContaining("consent");
        verifyNoInteractions(hasher, kycs, rateLimiter, aadhaarKycPort, verifications);
    }

    @Test
    void sendAadhaarOtp_aadhaarOfAnyPartnerEver_isConflict_beforeThePaidProviderCall() {
        when(kycs.existsByAadhaarNumberHash("aadhaar-hash")).thenReturn(true);

        assertThatThrownBy(() -> service().sendAadhaarOtp(AADHAAR, true, IP)).isInstanceOf(ConflictException.class);
        verifyNoInteractions(aadhaarKycPort, rateLimiter);
    }

    /** Redis must never hold Aadhaar numbers: the per-Aadhaar limit is keyed by the hash. */
    @Test
    void sendAadhaarOtp_isRateLimitedByTheHash_neverByTheNumber() {
        when(aadhaarKycPort.sendOtp(AADHAAR, PartnerIntakeService.AADHAAR_OTP_REASON)).thenReturn("ref-1");

        service().sendAadhaarOtp(AADHAAR, true, IP);

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(rateLimiter, times(2)).allow(keys.capture(), anyInt(), any(Duration.class));
        assertThat(keys.getAllValues()).containsExactly("partner-intake:aadhaar-send:hash:aadhaar-hash",
                "partner-intake:aadhaar-send:ip:" + IP);
        assertThat(keys.getAllValues()).noneMatch(key -> key.contains(AADHAAR));
    }

    @Test
    void sendAadhaarOtp_overTheLimit_neverReachesTheProvider() {
        when(rateLimiter.allow(startsWith("partner-intake:aadhaar-send:hash:"), eq(3), any(Duration.class)))
                .thenReturn(false);

        assertThatThrownBy(() -> service().sendAadhaarOtp(AADHAAR, true, IP)).isInstanceOf(BusinessRuleException.class);
        verifyNoInteractions(aadhaarKycPort);
    }

    @Test
    void sendAadhaarOtp_asksTheProviderWithThePartnerPurpose_andStagesTheCheckWithTheConsent() {
        when(aadhaarKycPort.sendOtp(AADHAAR, "Partner Registration KYC")).thenReturn("ref-1");

        PartnerAadhaarOtpChallengeView challenge = service().sendAadhaarOtp(AADHAAR, true, IP);

        ArgumentCaptor<PartnerAadhaarVerification> saved = ArgumentCaptor.forClass(PartnerAadhaarVerification.class);
        verify(verifications).save(saved.capture());
        PartnerAadhaarVerification verification = saved.getValue();
        assertThat(verification.getAadhaarNumber()).isEqualTo(AADHAAR);
        assertThat(verification.getAadhaarNumberHash()).isEqualTo("aadhaar-hash");
        assertThat(verification.getProviderReferenceId()).isEqualTo("ref-1");
        assertThat(verification.getStatus()).isEqualTo(PartnerAadhaarVerificationStatus.OTP_SENT);
        assertThat(verification.getConsentGivenAt()).isEqualTo(NOW);
        assertThat(verification.getConsentIp()).isEqualTo(IP);
        assertThat(verification.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(challenge.verificationId()).isEqualTo(VERIFICATION_ID);
        assertThat(challenge.expiresInSeconds()).isEqualTo(600);
    }

    @Test
    void sendAadhaarOtp_providerRefuses_nothingIsStaged() {
        when(aadhaarKycPort.sendOtp(AADHAAR, PartnerIntakeService.AADHAAR_OTP_REASON))
                .thenThrow(new BusinessRuleException("Invalid Aadhaar number"));

        assertThatThrownBy(() -> service().sendAadhaarOtp(AADHAAR, true, IP)).isInstanceOf(BusinessRuleException.class);
        verify(verifications, never()).save(any());
    }

    // ---- step 4: verify the Aadhaar OTP ------------------------------------------------------------

    private PartnerAadhaarVerification stagedCheck(Instant expiresAt) {
        PartnerAadhaarVerification verification = withId(new PartnerAadhaarVerification(AADHAAR, "aadhaar-hash",
                "ref-1", expiresAt, NOW.minusSeconds(60), IP), VERIFICATION_ID);
        when(verifications.findById(VERIFICATION_ID)).thenReturn(Optional.of(verification));
        return verification;
    }

    private static AadhaarVerifiedDetails details(String fullName, String gender, LocalDate dateOfBirth,
                                                  String stateName, String districtName) {
        return new AadhaarVerifiedDetails(fullName, "S/O: Ramesh Patel", gender, dateOfBirth, "12 MG Road", null,
                "380009", stateName, districtName, null);
    }

    @Test
    void verifyAadhaarOtp_rightOtp_locksTheNameAndDob_andPrefillsGenderStateAndCity() {
        PartnerAadhaarVerification verification = stagedCheck(NOW.plusSeconds(60));
        UUID gujarat = UUID.randomUUID();
        UUID ahmedabad = UUID.randomUUID();
        when(aadhaarKycPort.verifyOtp("ref-1", "123456")).thenReturn(
                details("  Ravi Patel ", "M", LocalDate.of(1990, 5, 15), "gujarat", " AHMEDABAD "));
        when(geography.listStates()).thenReturn(List.of(new StateSummary(UUID.randomUUID(), "Goa", "GA"),
                new StateSummary(gujarat, "Gujarat", "GJ")));
        when(geography.listCities(gujarat)).thenReturn(List.of(new CitySummary(ahmedabad, "Ahmedabad")));

        PartnerAadhaarVerificationView view = service().verifyAadhaarOtp(VERIFICATION_ID, "123456");

        assertThat(verification.getStatus()).isEqualTo(PartnerAadhaarVerificationStatus.VERIFIED);
        assertThat(verification.getVerifiedAt()).isEqualTo(NOW);
        assertThat(verification.getVerifiedFullName()).isEqualTo("Ravi Patel");
        assertThat(verification.getVerifiedDateOfBirth()).isEqualTo(LocalDate.of(1990, 5, 15));
        verify(verifications).save(verification);
        assertThat(view.fullName()).isEqualTo("Ravi Patel");
        assertThat(view.gender()).isEqualTo(PartnerGender.MALE);
        assertThat(view.genderAsProvided()).isEqualTo("M");
        assertThat(view.fatherName()).isEqualTo("S/O: Ramesh Patel");
        assertThat(view.stateId()).isEqualTo(gujarat);
        assertThat(view.cityId()).isEqualTo(ahmedabad);
        assertThat(view.pincode()).isEqualTo("380009");
    }

    @Test
    void verifyAadhaarOtp_stateOrDistrictNotInMasterdata_givesNullIds_notAnError() {
        stagedCheck(NOW.plusSeconds(60));
        when(aadhaarKycPort.verifyOtp("ref-1", "123456")).thenReturn(
                details("Ravi Patel", "X", LocalDate.of(1990, 5, 15), "Atlantis", "Nowhere"));
        when(geography.listStates()).thenReturn(List.of(new StateSummary(UUID.randomUUID(), "Gujarat", "GJ")));

        PartnerAadhaarVerificationView view = service().verifyAadhaarOtp(VERIFICATION_ID, "123456");

        assertThat(view.stateId()).isNull();
        assertThat(view.cityId()).isNull();
        assertThat(view.gender()).as("unknown provider gender: the admin picks").isNull();
        verify(geography, never()).listCities(any());
    }

    @Test
    void verifyAadhaarOtp_theThirdWrongOtp_failsTheCheckForGood_andWipesTheAadhaarNumber() {
        PartnerAadhaarVerification verification = stagedCheck(NOW.plusSeconds(60));
        when(aadhaarKycPort.verifyOtp("ref-1", "999999")).thenThrow(new BusinessRuleException("Invalid OTP"));

        for (int attempt = 1; attempt <= 2; attempt++) {
            assertThatThrownBy(() -> service().verifyAadhaarOtp(VERIFICATION_ID, "999999"))
                    .isInstanceOf(BusinessRuleException.class).hasMessage("Invalid OTP");
            assertThat(verification.getStatus()).isEqualTo(PartnerAadhaarVerificationStatus.OTP_SENT);
            assertThat(verification.getAttempts()).isEqualTo(attempt);
        }
        assertThatThrownBy(() -> service().verifyAadhaarOtp(VERIFICATION_ID, "999999"))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(verification.getStatus()).isEqualTo(PartnerAadhaarVerificationStatus.FAILED);
        assertThat(verification.getAadhaarNumber()).isNull();

        // Final: even the right OTP is not sent to the provider any more.
        assertThatThrownBy(() -> service().verifyAadhaarOtp(VERIFICATION_ID, "123456"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("send a new Aadhaar OTP");
        verify(aadhaarKycPort, times(3)).verifyOtp(anyString(), anyString());
    }

    @Test
    void verifyAadhaarOtp_partnerUnder18_failsTheCheck() {
        PartnerAadhaarVerification verification = stagedCheck(NOW.plusSeconds(60));
        when(aadhaarKycPort.verifyOtp("ref-1", "123456")).thenReturn(
                details("Young Person", "F", LocalDate.of(2008, 12, 24), "Gujarat", "Ahmedabad"));

        assertThatThrownBy(() -> service().verifyAadhaarOtp(VERIFICATION_ID, "123456"))
                .isInstanceOf(BusinessRuleException.class).hasMessage(PartnerChecks.UNDER_AGE_MESSAGE);
        assertThat(verification.getStatus()).isEqualTo(PartnerAadhaarVerificationStatus.FAILED);
        assertThat(verification.getAadhaarNumber()).isNull();
        assertThat(verification.getVerifiedFullName()).isNull();
    }

    @Test
    void verifyAadhaarOtp_noDateOfBirthFromTheProvider_failsTheCheck() {
        PartnerAadhaarVerification verification = stagedCheck(NOW.plusSeconds(60));
        when(aadhaarKycPort.verifyOtp("ref-1", "123456")).thenReturn(details("Ravi Patel", "M", null, null, null));

        assertThatThrownBy(() -> service().verifyAadhaarOtp(VERIFICATION_ID, "123456"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("register this partner manually");
        assertThat(verification.getStatus()).isEqualTo(PartnerAadhaarVerificationStatus.FAILED);
    }

    @Test
    void verifyAadhaarOtp_nameLongerThanPartnerNamesMayBe_failsTheCheck() {
        PartnerAadhaarVerification verification = stagedCheck(NOW.plusSeconds(60));
        when(aadhaarKycPort.verifyOtp("ref-1", "123456")).thenReturn(
                details("A".repeat(151), "M", LocalDate.of(1990, 5, 15), null, null));

        assertThatThrownBy(() -> service().verifyAadhaarOtp(VERIFICATION_ID, "123456"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("150 characters");
        assertThat(verification.getStatus()).isEqualTo(PartnerAadhaarVerificationStatus.FAILED);
    }

    @Test
    void verifyAadhaarOtp_alreadyVerified_isRejected_withoutAnotherPaidProviderCall() {
        PartnerAadhaarVerification verification = stagedCheck(NOW.plusSeconds(60));
        verification.markVerified(NOW.minusSeconds(30), "Ravi Patel", LocalDate.of(1990, 5, 15));

        assertThatThrownBy(() -> service().verifyAadhaarOtp(VERIFICATION_ID, "123456"))
                .isInstanceOf(ValidationException.class).hasMessageContaining("already been completed");
        verifyNoInteractions(aadhaarKycPort);
    }

    @Test
    void verifyAadhaarOtp_expired_isRejected_withoutCallingTheProvider() {
        stagedCheck(NOW.minusSeconds(1));

        assertThatThrownBy(() -> service().verifyAadhaarOtp(VERIFICATION_ID, "123456"))
                .isInstanceOf(ValidationException.class);
        verifyNoInteractions(aadhaarKycPort);
    }

    @Test
    void mapGender_understandsUidaiCodesAndSpelledOutValues() {
        assertThat(PartnerIntakeService.mapGender("M")).isEqualTo(PartnerGender.MALE);
        assertThat(PartnerIntakeService.mapGender(" male ")).isEqualTo(PartnerGender.MALE);
        assertThat(PartnerIntakeService.mapGender("F")).isEqualTo(PartnerGender.FEMALE);
        assertThat(PartnerIntakeService.mapGender("Female")).isEqualTo(PartnerGender.FEMALE);
        assertThat(PartnerIntakeService.mapGender("T")).isEqualTo(PartnerGender.OTHER);
        assertThat(PartnerIntakeService.mapGender("TRANSGENDER")).isEqualTo(PartnerGender.OTHER);
        assertThat(PartnerIntakeService.mapGender("other")).isEqualTo(PartnerGender.OTHER);
        assertThat(PartnerIntakeService.mapGender("X")).isNull();
        assertThat(PartnerIntakeService.mapGender(null)).isNull();
    }

    // ---- step 5: register --------------------------------------------------------------------------

    private PartnerMobileOtp verifiedOtp(Instant verifiedAt) {
        PartnerMobileOtp otp = withId(new PartnerMobileOtp(PartnerOtpPurpose.INTAKE, MOBILE, "hash",
                verifiedAt.plusSeconds(300)), OTP_ID);
        otp.markVerified(verifiedAt);
        when(mobileOtps.findByIdForUpdate(OTP_ID)).thenReturn(Optional.of(otp));
        return otp;
    }

    private PartnerAadhaarVerification verifiedCheck(Instant verifiedAt) {
        PartnerAadhaarVerification verification = withId(new PartnerAadhaarVerification(AADHAAR, "aadhaar-hash",
                "ref-1", verifiedAt.plusSeconds(300), verifiedAt.minusSeconds(60), IP), VERIFICATION_ID);
        verification.markVerified(verifiedAt, "Ravi Patel", LocalDate.of(1990, 5, 15));
        when(verifications.findByIdForUpdate(VERIFICATION_ID)).thenReturn(Optional.of(verification));
        return verification;
    }

    private static RegisterPartnerFromEkycCommand aRegistration() {
        PartnerAddressInput address = new PartnerAddressInput("12 MG Road", null, UUID.randomUUID(),
                UUID.randomUUID(), "380009");
        return new RegisterPartnerFromEkycCommand(OTP_ID, VERIFICATION_ID, PartnerGender.MALE, "Ramesh Patel",
                "ravi@example.com", 4, "ABCPE1234F", address, null);
    }

    private static PartnerView aPartnerView() {
        return new PartnerView(PARTNER_ID, "PRT0000001", "Ravi Patel", LocalDate.of(1990, 5, 15), PartnerGender.MALE,
                "Ramesh Patel", MOBILE, true, NOW, "ravi@example.com", 4, PartnerStatus.PENDING_APPROVAL, null, null,
                null, null, List.of(), null, 0, 0, NOW, NOW);
    }

    @Test
    void register_takesTheLockedValuesFromTheProofs_andTheRestFromTheForm_thenUsesUpBothProofs() {
        PartnerMobileOtp otp = verifiedOtp(NOW.minus(Duration.ofMinutes(20)));
        PartnerAadhaarVerification verification = verifiedCheck(NOW.minus(Duration.ofMinutes(15)));
        when(partnerService.register(any(PartnerRegistration.class))).thenReturn(aPartnerView());
        RegisterPartnerFromEkycCommand command = aRegistration();

        PartnerView partner = service().register(command);

        ArgumentCaptor<PartnerRegistration> registration = ArgumentCaptor.forClass(PartnerRegistration.class);
        verify(partnerService).register(registration.capture());
        PartnerRegistration sent = registration.getValue();
        assertThat(sent.fullName()).isEqualTo("Ravi Patel");
        assertThat(sent.dateOfBirth()).isEqualTo(LocalDate.of(1990, 5, 15));
        assertThat(sent.mobileNumber()).isEqualTo(MOBILE);
        assertThat(sent.mobileVerifiedAt()).isEqualTo(NOW.minus(Duration.ofMinutes(20)));
        assertThat(sent.aadhaarNumber()).isEqualTo(AADHAAR);
        assertThat(sent.aadhaarEkyc()).isEqualTo(new PartnerRegistration.AadhaarEkycProof(
                NOW.minus(Duration.ofMinutes(15)), "ref-1"));
        assertThat(sent.gender()).isEqualTo(PartnerGender.MALE);
        assertThat(sent.fatherName()).isEqualTo("Ramesh Patel");
        assertThat(sent.email()).isEqualTo("ravi@example.com");
        assertThat(sent.workExperienceYears()).isEqualTo(4);
        assertThat(sent.panNumber()).isEqualTo("ABCPE1234F");
        assertThat(sent.permanentAddress()).isEqualTo(command.permanentAddress());
        assertThat(sent.currentAddress()).isNull();
        assertThat(sent.historyReason()).isEqualTo(PartnerIntakeService.EKYC_REGISTRATION_REASON);

        assertThat(partner.id()).isEqualTo(PARTNER_ID);
        assertThat(otp.isConsumed()).isTrue();
        assertThat(otp.getConsumedByPartnerId()).isEqualTo(PARTNER_ID);
        assertThat(verification.isConsumed()).isTrue();
        assertThat(verification.getConsumedByPartnerId()).isEqualTo(PARTNER_ID);
        // The staged personal data is wiped once it has been copied into the partner.
        assertThat(verification.getAadhaarNumber()).isNull();
        assertThat(verification.getVerifiedFullName()).isNull();
        assertThat(verification.getVerifiedDateOfBirth()).isNull();
    }

    /** Always SMS proof first, then Aadhaar proof: two registrations can then never wait on each other in a circle. */
    @Test
    void register_locksTheSmsProofBeforeTheAadhaarProof() {
        verifiedOtp(NOW.minusSeconds(60));
        verifiedCheck(NOW.minusSeconds(60));
        when(partnerService.register(any(PartnerRegistration.class))).thenReturn(aPartnerView());

        service().register(aRegistration());

        InOrder order = inOrder(mobileOtps, verifications);
        order.verify(mobileOtps).findByIdForUpdate(OTP_ID);
        order.verify(verifications).findByIdForUpdate(VERIFICATION_ID);
    }

    @Test
    void register_mobileNotVerifiedYet_isRefused_andNothingIsCreated() {
        PartnerMobileOtp unverified = withId(new PartnerMobileOtp(PartnerOtpPurpose.INTAKE, MOBILE, "hash",
                NOW.plusSeconds(300)), OTP_ID);
        when(mobileOtps.findByIdForUpdate(OTP_ID)).thenReturn(Optional.of(unverified));

        assertThatThrownBy(() -> service().register(aRegistration()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("mobile number has not been verified");
        verifyNoInteractions(partnerService);
    }

    @Test
    void register_smsProofAlreadyUsed_isRefused() {
        verifiedOtp(NOW.minusSeconds(60)).markConsumed(NOW.minusSeconds(30), UUID.randomUUID());

        assertThatThrownBy(() -> service().register(aRegistration()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already been used");
        verifyNoInteractions(partnerService);
    }

    @Test
    void register_smsProofOlderThan60Minutes_isRefused() {
        verifiedOtp(NOW.minus(Duration.ofMinutes(61)));

        assertThatThrownBy(() -> service().register(aRegistration()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("more than 60 minutes old");
        verifyNoInteractions(partnerService);
    }

    @Test
    void register_smsProofExactly60MinutesOld_isStillAccepted() {
        verifiedOtp(NOW.minus(Duration.ofMinutes(60)));
        verifiedCheck(NOW.minusSeconds(60));
        when(partnerService.register(any(PartnerRegistration.class))).thenReturn(aPartnerView());

        service().register(aRegistration());

        verify(partnerService).register(any(PartnerRegistration.class));
    }

    @Test
    void register_aadhaarCheckNotVerified_isRefused() {
        verifiedOtp(NOW.minusSeconds(60));
        PartnerAadhaarVerification pending = withId(new PartnerAadhaarVerification(AADHAAR, "aadhaar-hash", "ref-1",
                NOW.plusSeconds(300), NOW.minusSeconds(60), IP), VERIFICATION_ID);
        when(verifications.findByIdForUpdate(VERIFICATION_ID)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> service().register(aRegistration()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Aadhaar e-KYC has not been completed");
        verifyNoInteractions(partnerService);
    }

    @Test
    void register_aadhaarProofAlreadyUsed_isRefused() {
        verifiedOtp(NOW.minusSeconds(60));
        verifiedCheck(NOW.minusSeconds(60)).markConsumed(NOW.minusSeconds(30), UUID.randomUUID());

        assertThatThrownBy(() -> service().register(aRegistration()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Aadhaar verification has already been used");
        verifyNoInteractions(partnerService);
    }

    @Test
    void register_aadhaarProofOlderThan60Minutes_isRefused() {
        verifiedOtp(NOW.minusSeconds(60));
        verifiedCheck(NOW.minus(Duration.ofMinutes(61)));

        assertThatThrownBy(() -> service().register(aRegistration()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Aadhaar verification is more than 60");
        verifyNoInteractions(partnerService);
    }

    /** E.g. the PAN belongs to another partner: the proofs stay usable, so the admin can fix the PAN and retry. */
    @Test
    void register_refusedByThePartnerRules_leavesBothProofsUnused() {
        PartnerMobileOtp otp = verifiedOtp(NOW.minusSeconds(60));
        PartnerAadhaarVerification verification = verifiedCheck(NOW.minusSeconds(60));
        when(partnerService.register(any(PartnerRegistration.class)))
                .thenThrow(new ConflictException("A partner with this PAN already exists."));

        assertThatThrownBy(() -> service().register(aRegistration())).isInstanceOf(ConflictException.class);
        assertThat(otp.isConsumed()).isFalse();
        assertThat(verification.isConsumed()).isFalse();
        assertThat(verification.getAadhaarNumber()).isEqualTo(AADHAAR);
    }
}
