package in.anytimework.atwbackend.partner;

import in.anytimework.atwbackend.notification.CapturingSmsSender;
import in.anytimework.atwbackend.notification.application.SmsMessage;
import in.anytimework.atwbackend.partner.application.CreatePartnerCommand;
import in.anytimework.atwbackend.partner.application.CreatePartnerCommissionRuleCommand;
import in.anytimework.atwbackend.partner.application.PartnerAadhaarVerificationView;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleService;
import in.anytimework.atwbackend.partner.application.PartnerIntakeService;
import in.anytimework.atwbackend.partner.application.PartnerService;
import in.anytimework.atwbackend.partner.application.PartnerView;
import in.anytimework.atwbackend.partner.application.RegisterPartnerFromEkycCommand;
import in.anytimework.atwbackend.partner.application.UpdatePartnerCommand;
import in.anytimework.atwbackend.partner.domain.PartnerGender;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.security.PartnerIdentityNumberHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Slice 2b - the Aadhaar e-KYC way of adding a partner - against the real local Postgres (so V93 itself is
 * exercised), with the stub Aadhaar provider (only OTP 123456 works) and SMS captured instead of sent. Proves
 * what a Mockito test cannot: the staged Aadhaar number really is ciphertext on disk and really is wiped, the
 * proofs really are single-use even when two registrations race, wrong codes really are counted in the
 * database although the call fails, and V93's CHECK constraints reject impossible rows.
 *
 * <p>The test database is shared and never rolled back: every mobile, Aadhaar, PAN and client IP is random
 * (the IP and the numbers are also rate-limit keys in Redis), and every test makes its own default rule.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(PartnerIntakeIntegrationTest.SmsTestConfig.class)
class PartnerIntakeIntegrationTest {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String STUB_AADHAAR_OTP = "123456";
    private static final Pattern SMS_CODE = Pattern.compile("verification code is (\\d{6})\\.");

    @Autowired
    private PartnerIntakeService intake;
    @Autowired
    private PartnerService partnerService;
    @Autowired
    private PartnerCommissionRuleService ruleService;
    @Autowired
    private PartnerIdentityNumberHasher hasher;
    @Autowired
    private CapturingSmsSender smsSender;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void makeOwnDefaultRule() {
        ruleService.makeDefault(ruleService.create(new CreatePartnerCommissionRuleCommand(
                "IT intake default " + unique(), null, new BigDecimal("10.00"), new BigDecimal("10.00"), null)).id());
    }

    // ---- test data helpers ---------------------------------------------------------------------------

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String digits(int count) {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < count; i++) {
            value.append(RANDOM.nextInt(10));
        }
        return value.toString();
    }

    private static char letter() {
        return (char) ('A' + RANDOM.nextInt(26));
    }

    private static String randomMobile() {
        return "9" + digits(9);
    }

    private static String randomAadhaar() {
        return (2 + RANDOM.nextInt(8)) + digits(11);
    }

    private static String randomPan() {
        return "" + letter() + letter() + letter() + 'P' + letter() + digits(4) + letter();
    }

    private static String randomIp() {
        return "10." + RANDOM.nextInt(256) + "." + RANDOM.nextInt(256) + "." + RANDOM.nextInt(256);
    }

    /** Sends the SMS code and reads it back from the captured message, like the partner reading their phone. */
    private SentCode sendSmsCode(String mobile) {
        UUID otpId = intake.sendMobileOtp(mobile, randomIp()).otpId();
        SmsMessage sms = smsSender.last();
        assertThat(sms.toMobileNumber()).isEqualTo(mobile);
        Matcher matcher = SMS_CODE.matcher(sms.body());
        assertThat(matcher.find()).as("SMS text: %s", sms.body()).isTrue();
        return new SentCode(otpId, matcher.group(1));
    }

    private record SentCode(UUID otpId, String code) {
    }

    private record Proofs(UUID otpId, UUID verificationId, String mobile, String aadhaar) {
    }

    /** Steps 1-4 with a fresh mobile number and Aadhaar. */
    private Proofs verifiedProofs() {
        String mobile = randomMobile();
        String aadhaar = randomAadhaar();
        SentCode sent = sendSmsCode(mobile);
        intake.verifyMobileOtp(sent.otpId(), sent.code());
        UUID verificationId = intake.sendAadhaarOtp(aadhaar, true, randomIp()).verificationId();
        intake.verifyAadhaarOtp(verificationId, STUB_AADHAAR_OTP);
        return new Proofs(sent.otpId(), verificationId, mobile, aadhaar);
    }

    private static RegisterPartnerFromEkycCommand registration(Proofs proofs, String pan, String email) {
        return new RegisterPartnerFromEkycCommand(proofs.otpId(), proofs.verificationId(), PartnerGender.MALE,
                "Stub Father Name", email, 2, pan, null, null);
    }

    private PartnerView registerManually(String mobile, String aadhaar) {
        return partnerService.create(new CreatePartnerCommand("IT Manual " + unique(), LocalDate.of(1990, 5, 15),
                PartnerGender.FEMALE, null, mobile, null, 1, aadhaar, randomPan(), null, null));
    }

    private Map<String, Object> verificationRow(UUID verificationId) {
        return jdbc.queryForMap("SELECT * FROM partner_aadhaar_verification WHERE id = ?", verificationId);
    }

    // ---- the whole flow ----------------------------------------------------------------------------

    @Test
    void wholeFlow_registersThePartnerFromTheProofs_andWipesTheStagedPersonalData() {
        String mobile = randomMobile();
        String aadhaar = randomAadhaar();

        SentCode sent = sendSmsCode(mobile);
        String storedCode = jdbc.queryForObject("SELECT code_hash FROM partner_mobile_otp WHERE id = ?", String.class,
                sent.otpId());
        assertThat(storedCode).as("only a BCrypt hash of the code is stored").startsWith("$2").doesNotContain(sent.code());
        intake.verifyMobileOtp(sent.otpId(), sent.code());

        UUID verificationId = intake.sendAadhaarOtp(aadhaar, true, randomIp()).verificationId();
        Map<String, Object> staged = verificationRow(verificationId);
        assertThat((String) staged.get("aadhaar_number")).as("encrypted at rest").isNotBlank().doesNotContain(aadhaar);
        assertThat(staged.get("aadhaar_number_hash")).isEqualTo(hasher.hash(aadhaar));
        assertThat(staged.get("consent_given_at")).isNotNull();

        PartnerAadhaarVerificationView details = intake.verifyAadhaarOtp(verificationId, STUB_AADHAAR_OTP);
        assertThat(details.fullName()).isEqualTo("Stub Verified Worker");
        assertThat(details.dateOfBirth()).isEqualTo(LocalDate.of(1995, 1, 1));
        assertThat(details.gender()).isEqualTo(PartnerGender.MALE);

        PartnerView partner = intake.register(new RegisterPartnerFromEkycCommand(sent.otpId(), verificationId,
                PartnerGender.MALE, "Stub Father Name", null, 2, randomPan(), null, null));

        assertThat(partner.fullName()).isEqualTo("Stub Verified Worker");
        assertThat(partner.dateOfBirth()).isEqualTo(LocalDate.of(1995, 1, 1));
        assertThat(partner.mobileNumber()).isEqualTo(mobile);
        assertThat(partner.mobileVerified()).isTrue();
        assertThat(partner.email()).isNull();
        assertThat(partner.status()).isEqualTo(PartnerStatus.PENDING_APPROVAL);
        assertThat(partner.kyc().aadhaarVerifiedByEkyc()).isTrue();
        assertThat(partner.kyc().aadhaarEkycReference()).startsWith("stub-");
        assertThat(partner.kyc().verified()).as("the admin still checks the PAN").isFalse();
        assertThat(jdbc.queryForObject("SELECT aadhaar_number_hash FROM partner_kyc WHERE partner_id = ?", String.class,
                partner.id())).isEqualTo(hasher.hash(aadhaar));
        assertThat(jdbc.queryForObject("SELECT reason FROM partner_status_history WHERE partner_id = ?", String.class,
                partner.id())).isEqualTo("Registered through Aadhaar e-KYC");

        Map<String, Object> used = verificationRow(verificationId);
        assertThat(used.get("aadhaar_number")).isNull();
        assertThat(used.get("verified_full_name")).isNull();
        assertThat(used.get("verified_date_of_birth")).isNull();
        assertThat(used.get("consumed_by_partner_id")).isEqualTo(partner.id());
        assertThat(jdbc.queryForObject("SELECT consumed_by_partner_id FROM partner_mobile_otp WHERE id = ?", UUID.class,
                sent.otpId())).isEqualTo(partner.id());
    }

    // ---- single use ----------------------------------------------------------------------------------

    @Test
    void proofsAreSingleUse_aSecondRegistrationWithTheSameProofsIsRefused() {
        Proofs proofs = verifiedProofs();
        intake.register(registration(proofs, randomPan(), null));

        assertThatThrownBy(() -> intake.register(registration(proofs, randomPan(), null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already been used");
    }

    /** The row lock makes the second registration wait, then see the proofs as used - never two partners. */
    @Test
    void twoRegistrationsRacingWithTheSameProofs_exactlyOneSucceeds() throws Exception {
        Proofs proofs = verifiedProofs();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<PartnerView>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String pan = randomPan();
                Callable<PartnerView> register = () -> {
                    start.await();
                    return intake.register(registration(proofs, pan, null));
                };
                results.add(pool.submit(register));
            }
            start.countDown();

            int succeeded = 0;
            List<Throwable> failures = new ArrayList<>();
            for (Future<PartnerView> result : results) {
                try {
                    result.get(30, TimeUnit.SECONDS);
                    succeeded++;
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
            assertThat(succeeded).isEqualTo(1);
            assertThat(failures).singleElement().isInstanceOf(BusinessRuleException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM partner WHERE mobile_number = ?", Integer.class,
                    proofs.mobile())).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void refusedRegistration_leavesTheProofsUsable_soTheAdminCanFixTheFormAndRetry() {
        Proofs proofs = verifiedProofs();
        String takenPan = randomPan();
        partnerService.create(new CreatePartnerCommand("IT PAN owner " + unique(), LocalDate.of(1990, 5, 15),
                PartnerGender.MALE, null, randomMobile(), null, 1, randomAadhaar(), takenPan, null, null));

        assertThatThrownBy(() -> intake.register(registration(proofs, takenPan, null)))
                .isInstanceOf(ConflictException.class);
        assertThat(verificationRow(proofs.verificationId()).get("consumed_at")).isNull();

        PartnerView partner = intake.register(registration(proofs, randomPan(), null));
        assertThat(partner.mobileNumber()).isEqualTo(proofs.mobile());
    }

    @Test
    void proofVerifiedMoreThan60MinutesAgo_isRefused() {
        Proofs proofs = verifiedProofs();
        jdbc.update("UPDATE partner_mobile_otp SET verified_at = now() - interval '61 minutes' WHERE id = ?",
                proofs.otpId());

        assertThatThrownBy(() -> intake.register(registration(proofs, randomPan(), null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("more than 60 minutes old");
    }

    // ---- attempts are really counted ------------------------------------------------------------------

    /** The failing call throws, yet the attempt is in the database: steps 2 and 4 commit before they throw. */
    @Test
    void wrongSmsCodes_areCountedInTheDatabase_andTheRightCodeStillWorksAfterwards() {
        SentCode sent = sendSmsCode(randomMobile());
        String wrong = sent.code().equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> intake.verifyMobileOtp(sent.otpId(), wrong)).isInstanceOf(ValidationException.class);
        }
        assertThat(jdbc.queryForObject("SELECT attempts FROM partner_mobile_otp WHERE id = ?", Integer.class,
                sent.otpId())).isEqualTo(2);

        intake.verifyMobileOtp(sent.otpId(), sent.code());
        assertThat(jdbc.queryForObject("SELECT verified_at IS NOT NULL FROM partner_mobile_otp WHERE id = ?",
                Boolean.class, sent.otpId())).isTrue();
    }

    @Test
    void threeWrongAadhaarOtps_failTheCheck_andWipeTheAadhaarNumberOnDisk() {
        UUID verificationId = intake.sendAadhaarOtp(randomAadhaar(), true, randomIp()).verificationId();

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> intake.verifyAadhaarOtp(verificationId, "000000"))
                    .isInstanceOf(BusinessRuleException.class);
        }

        Map<String, Object> failed = verificationRow(verificationId);
        assertThat(failed.get("status")).isEqualTo("FAILED");
        assertThat(failed.get("attempts")).isEqualTo(3);
        assertThat(failed.get("aadhaar_number")).isNull();
        assertThatThrownBy(() -> intake.verifyAadhaarOtp(verificationId, STUB_AADHAAR_OTP))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("send a new Aadhaar OTP");
    }

    // ---- duplicates are refused before sending anything ---------------------------------------------

    @Test
    void mobileOfAnExistingPartner_isRefusedBeforeAnySmsIsSent() {
        String mobile = randomMobile();
        registerManually(mobile, randomAadhaar());

        assertThatThrownBy(() -> intake.sendMobileOtp(mobile, randomIp())).isInstanceOf(ConflictException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM partner_mobile_otp WHERE mobile_number = ?",
                Integer.class, mobile)).isZero();
    }

    @Test
    void aadhaarOfAnExistingPartner_isRefusedBeforeTheProviderIsAsked() {
        String aadhaar = randomAadhaar();
        registerManually(randomMobile(), aadhaar);

        assertThatThrownBy(() -> intake.sendAadhaarOtp(aadhaar, true, randomIp())).isInstanceOf(ConflictException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM partner_aadhaar_verification WHERE aadhaar_number_hash = ?",
                Integer.class, hasher.hash(aadhaar))).isZero();
    }

    // ---- optional email, edits after e-KYC, database guarantees -------------------------------------

    /** NULL emails never collide on the unique index (and the service never runs "email IS NULL" checks). */
    @Test
    void severalPartnersWithoutEmail_canBeRegistered() {
        PartnerView first = intake.register(registration(verifiedProofs(), randomPan(), null));
        PartnerView second = intake.register(registration(verifiedProofs(), randomPan(), null));
        PartnerView manual = registerManually(randomMobile(), randomAadhaar());

        assertThat(List.of(first.email() == null, second.email() == null, manual.email() == null))
                .containsOnly(true);
    }

    @Test
    void editingTheNameAfterEkyc_removesTheEkycMarkInTheDatabase() {
        PartnerView partner = intake.register(registration(verifiedProofs(), randomPan(), null));

        PartnerView edited = partnerService.update(partner.id(), new UpdatePartnerCommand("Corrected Name",
                partner.dateOfBirth(), partner.gender(), partner.fatherName(), partner.mobileNumber(), null, 2));

        assertThat(edited.kyc().aadhaarVerifiedByEkyc()).isFalse();
        assertThat(edited.mobileVerified()).as("same mobile number: still verified").isTrue();
        Map<String, Object> kyc = jdbc.queryForMap(
                "SELECT aadhaar_ekyc_verified_at, aadhaar_ekyc_reference FROM partner_kyc WHERE partner_id = ?",
                partner.id());
        assertThat(kyc.get("aadhaar_ekyc_verified_at")).isNull();
        assertThat(kyc.get("aadhaar_ekyc_reference")).isNull();
    }

    @Test
    void database_rejectsImpossibleStagingRows_evenWhenTheServiceIsBypassed() {
        UUID partnerId = registerManually(randomMobile(), randomAadhaar()).id();

        // A code used for a registration without ever being verified.
        assertThatThrownBy(() -> jdbc.update("INSERT INTO partner_mobile_otp (id, purpose, mobile_number, code_hash, "
                + "expires_at, consumed_at, consumed_by_partner_id) VALUES (?, 'INTAKE', '9000000000', 'x', now(), now(), ?)",
                UUID.randomUUID(), partnerId))
                .isInstanceOf(DataIntegrityViolationException.class);
        // A purpose the code does not know.
        assertThatThrownBy(() -> jdbc.update("INSERT INTO partner_mobile_otp (id, purpose, mobile_number, code_hash, "
                + "expires_at) VALUES (?, 'UNKNOWN', '9000000000', 'x', now())", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // VERIFIED without a verification time.
        assertThatThrownBy(() -> jdbc.update("INSERT INTO partner_aadhaar_verification (id, aadhaar_number_hash, "
                + "provider_reference_id, status, expires_at, consent_given_at) VALUES (?, 'h', 'r', 'VERIFIED', now(), "
                + "now())", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // A FAILED check used for a registration.
        assertThatThrownBy(() -> jdbc.update("INSERT INTO partner_aadhaar_verification (id, aadhaar_number_hash, "
                + "provider_reference_id, status, expires_at, consent_given_at, consumed_at, consumed_by_partner_id) "
                + "VALUES (?, 'h', 'r', 'FAILED', now(), now(), now(), ?)", UUID.randomUUID(), partnerId))
                .isInstanceOf(DataIntegrityViolationException.class);
        // An e-KYC time without its provider reference.
        assertThatThrownBy(() -> jdbc.update("UPDATE partner_kyc SET aadhaar_ekyc_verified_at = now(), "
                + "aadhaar_ekyc_reference = NULL WHERE partner_id = ?", partnerId))
                .isInstanceOf(DataIntegrityViolationException.class);
        // A partner with a gender outside the three values.
        assertThatThrownBy(() -> jdbc.update("UPDATE partner SET gender = 'UNKNOWN' WHERE id = ?", partnerId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @TestConfiguration
    static class SmsTestConfig {
        @Bean
        @Primary
        CapturingSmsSender capturingSmsSender() {
            return new CapturingSmsSender();
        }
    }
}
