package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.kyc.application.AadhaarKycPort;
import in.anytimework.atwbackend.kyc.application.AadhaarVerifiedDetails;
import in.anytimework.atwbackend.masterdata.application.lookup.CitySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import in.anytimework.atwbackend.notification.application.NotificationService;
import in.anytimework.atwbackend.partner.domain.PartnerAadhaarVerification;
import in.anytimework.atwbackend.partner.domain.PartnerAadhaarVerificationRepository;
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
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

/**
 * The "add a partner through Aadhaar e-KYC" wizard - the other way of adding a partner besides the manual form
 * ({@code PartnerService.create}). Five steps, one public method each:
 *
 * <ol>
 *   <li>{@link #sendMobileOtp} - SMS a 6-digit code to the partner's mobile number;</li>
 *   <li>{@link #verifyMobileOtp} - the admin types the code the partner received;</li>
 *   <li>{@link #sendAadhaarOtp} - with the partner's consent, the e-KYC provider sends an OTP to the mobile
 *       number UIDAI has for this Aadhaar;</li>
 *   <li>{@link #verifyAadhaarOtp} - the admin types that OTP; UIDAI's verified details come back to pre-fill
 *       the form (name and date of birth locked, the rest editable);</li>
 *   <li>{@link #register} - the admin adds the remaining fields; the partner is created from the two proofs.</li>
 * </ol>
 *
 * <p><strong>Proofs are chained to the registration</strong> (unlike the worker wizard, where the two OTP steps
 * are independent of creating the worker): {@link #register} must present a verified, unused SMS code and a
 * verified, unused e-KYC, each verified within the last {@link #REGISTRATION_WINDOW}, and it consumes both in
 * the same transaction that creates the partner.</p>
 *
 * <p><strong>No database transaction is open during a provider call</strong> (SMS, Aadhaar): steps 1-4 are not
 * {@code @Transactional}, so each repository call commits on its own and a slow provider never holds a database
 * connection. Steps 2 and 4 rely on that on purpose: a wrong code must still count as an attempt, which a
 * rolled-back transaction would undo (same reasoning as {@code WorkerIntakeService}).</p>
 *
 * <p>Reused, not rebuilt: the kyc module's {@link AadhaarKycPort} (stub locally, Sandbox.co.in when configured),
 * the notification module's SMS sending, the shared Redis {@link RateLimiter}, masterdata's geography lookup.</p>
 */
@Service
public class PartnerIntakeService {

    static final Duration MOBILE_OTP_TTL = Duration.ofMinutes(10);
    static final Duration AADHAAR_OTP_TTL = Duration.ofMinutes(10);
    /** How long a verified SMS code / e-KYC can still be used to register. */
    static final Duration REGISTRATION_WINDOW = Duration.ofMinutes(60);
    static final int MAX_MOBILE_OTP_ATTEMPTS = 5;
    static final int MAX_AADHAAR_OTP_ATTEMPTS = 3;
    static final Duration SEND_RATE_LIMIT_WINDOW = Duration.ofMinutes(10);
    static final int MAX_SENDS_PER_SUBJECT = 3;
    static final int MAX_SENDS_PER_IP = 10;
    /** The purpose the e-KYC provider records for every partner Aadhaar check. */
    static final String AADHAAR_OTP_REASON = "Partner Registration KYC";
    static final String EKYC_REGISTRATION_REASON = "Registered through Aadhaar e-KYC";
    static final String INVALID_CODE = "Invalid or expired verification code";

    private static final int MAX_CONCURRENT_VERIFY_RETRIES = 5;
    private static final int MAX_FULL_NAME_LENGTH = 150;
    /** Sized for the longest IPv6 text form - matches partner_aadhaar_verification.consent_ip. */
    private static final int MAX_IP_LENGTH = 45;

    private final PartnerMobileOtpRepository mobileOtps;
    private final PartnerAadhaarVerificationRepository verifications;
    private final PartnerRepository partners;
    private final PartnerKycRepository kycs;
    private final PartnerService partnerService;
    private final PartnerIdentityNumberHasher identityHasher;
    private final AadhaarKycPort aadhaarKycPort;
    private final NotificationService notificationService;
    private final GeographyLookupService geographyLookup;
    private final RateLimiter rateLimiter;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    PartnerIntakeService(PartnerMobileOtpRepository mobileOtps, PartnerAadhaarVerificationRepository verifications,
                         PartnerRepository partners, PartnerKycRepository kycs, PartnerService partnerService,
                         PartnerIdentityNumberHasher identityHasher, AadhaarKycPort aadhaarKycPort,
                         NotificationService notificationService, GeographyLookupService geographyLookup,
                         RateLimiter rateLimiter, PasswordEncoder passwordEncoder, Clock clock) {
        this.mobileOtps = mobileOtps;
        this.verifications = verifications;
        this.partners = partners;
        this.kycs = kycs;
        this.partnerService = partnerService;
        this.identityHasher = identityHasher;
        this.aadhaarKycPort = aadhaarKycPort;
        this.notificationService = notificationService;
        this.geographyLookup = geographyLookup;
        this.rateLimiter = rateLimiter;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    // ---- step 1 ------------------------------------------------------------------------------------------

    /**
     * Sends a 6-digit SMS code. The code is saved (as a hash) and committed BEFORE the SMS goes out, so a
     * database problem never sends a code that cannot work; if the SMS then fails, the saved row simply expires.
     *
     * @throws ConflictException     (409) a partner who is not TERMINATED already has this number - checked
     *                               first, so no SMS is wasted on a registration that would fail anyway
     * @throws BusinessRuleException (422) more than 3 codes for this number, or 10 from this admin's IP, in 10
     *                               minutes; or the SMS provider failed
     */
    public PartnerMobileOtpChallengeView sendMobileOtp(String mobileNumber, String clientIp) {
        if (partners.existsByMobileNumberAndStatusNot(mobileNumber, PartnerStatus.TERMINATED)) {
            throw new ConflictException("A partner with this mobile number already exists.");
        }
        requireWithinRateLimit("mobile-send:number:" + mobileNumber, MAX_SENDS_PER_SUBJECT);
        requireWithinRateLimit("mobile-send:ip:" + clientIp, MAX_SENDS_PER_IP);

        String code = generateOtpCode();
        PartnerMobileOtp otp = mobileOtps.save(new PartnerMobileOtp(PartnerOtpPurpose.INTAKE, mobileNumber,
                passwordEncoder.encode(code), clock.instant().plus(MOBILE_OTP_TTL)));
        // Word for word the worker wizard's text: SMS in India must match a registered (DLT) template, and the
        // SMS provider sends every message under the one registered template.
        notificationService.sendSms(mobileNumber, "Your Anytime Work verification code is " + code
                + ". It expires in " + MOBILE_OTP_TTL.toMinutes() + " minutes.");
        return new PartnerMobileOtpChallengeView(otp.getId(), (int) MOBILE_OTP_TTL.toSeconds());
    }

    // ---- step 2 ------------------------------------------------------------------------------------------

    /**
     * Checks the SMS code. Verifying a code that is already verified (and not yet used) changes nothing, so a
     * retried request is harmless. Two requests for the same code at the same moment are retried internally
     * against the latest row (optimistic locking), never lost.
     *
     * @throws ValidationException   (400) unknown, expired or already-used code, or a wrong code - one message
     *                               for all, so nobody can probe which case it was
     * @throws BusinessRuleException (422) 5 wrong tries - a new code must be requested
     */
    public void verifyMobileOtp(UUID otpId, String code) {
        for (int attempt = 0; attempt < MAX_CONCURRENT_VERIFY_RETRIES; attempt++) {
            try {
                attemptVerifyMobileOtp(otpId, code);
                return;
            } catch (ObjectOptimisticLockingFailureException e) {
                // Another request for this code committed first; try again against the row as it is now.
            }
        }
        throw new ValidationException(INVALID_CODE);
    }

    private void attemptVerifyMobileOtp(UUID otpId, String code) {
        PartnerMobileOtp otp = mobileOtps.findById(otpId)
                .filter(found -> found.getPurpose() == PartnerOtpPurpose.INTAKE)
                .orElseThrow(() -> new ValidationException(INVALID_CODE));
        if (otp.isConsumed()) {
            throw new ValidationException(INVALID_CODE);
        }
        if (otp.isVerified()) {
            return;
        }
        if (otp.isExpired(clock.instant())) {
            throw new ValidationException(INVALID_CODE);
        }
        if (otp.getAttempts() >= MAX_MOBILE_OTP_ATTEMPTS) {
            throw new BusinessRuleException("Too many invalid attempts. Please request a new code.");
        }
        otp.incrementAttempts();
        if (!passwordEncoder.matches(code, otp.getCodeHash())) {
            mobileOtps.save(otp);
            throw new ValidationException(INVALID_CODE);
        }
        otp.markVerified(clock.instant());
        mobileOtps.save(otp);
    }

    // ---- step 3 ------------------------------------------------------------------------------------------

    /**
     * Starts an Aadhaar e-KYC check. Checked in this order, so a request that would fail anyway never reaches
     * the (paid) provider: consent, Aadhaar already used by a partner, rate limits, then the provider call.
     *
     * @throws ValidationException   (400) consent not given
     * @throws ConflictException     (409) this Aadhaar already belongs to a partner (any status, ever)
     * @throws BusinessRuleException (422) more than 3 sends for this Aadhaar, or 10 from this admin's IP, in 10
     *                               minutes; or the provider rejected the request
     */
    public PartnerAadhaarOtpChallengeView sendAadhaarOtp(String aadhaarNumber, boolean consentGiven, String clientIp) {
        if (!consentGiven) {
            throw new ValidationException("The partner's consent is required before verifying their Aadhaar.");
        }
        String hash = identityHasher.hash(aadhaarNumber);
        if (kycs.existsByAadhaarNumberHash(hash)) {
            throw new ConflictException("A partner with this Aadhaar number already exists.");
        }
        // The hash, never the number itself, is the rate-limit key - Redis must not hold Aadhaar numbers.
        requireWithinRateLimit("aadhaar-send:hash:" + hash, MAX_SENDS_PER_SUBJECT);
        requireWithinRateLimit("aadhaar-send:ip:" + clientIp, MAX_SENDS_PER_IP);

        String referenceId = aadhaarKycPort.sendOtp(aadhaarNumber, AADHAAR_OTP_REASON);
        Instant now = clock.instant();
        PartnerAadhaarVerification verification = verifications.save(new PartnerAadhaarVerification(aadhaarNumber,
                hash, referenceId, now.plus(AADHAAR_OTP_TTL), now, truncate(clientIp, MAX_IP_LENGTH)));
        return new PartnerAadhaarOtpChallengeView(verification.getId(), (int) AADHAAR_OTP_TTL.toSeconds());
    }

    // ---- step 4 ------------------------------------------------------------------------------------------

    /**
     * Checks the Aadhaar OTP with the provider and returns UIDAI's details for the form. The verification
     * becomes FAILED (final - send a new Aadhaar OTP) on the 3rd wrong OTP, when the partner is under 18, or
     * when the provider's name cannot be stored (missing, or longer than the 150 characters partner names may
     * have - such a partner is registered manually).
     *
     * <p>Not retried on a concurrent update (unlike step 2): the provider OTP is single-use, so a blind retry
     * would only repeat a paid call that must fail. Two submits of the same OTP at the same moment answer the
     * second one with 409 (via {@code GlobalExceptionHandler}).</p>
     *
     * @throws ValidationException   (400) unknown, expired or already-verified check
     * @throws BusinessRuleException (422) wrong OTP / provider error, the check has FAILED, under 18, unusable name
     */
    public PartnerAadhaarVerificationView verifyAadhaarOtp(UUID verificationId, String otp) {
        PartnerAadhaarVerification verification = verifications.findById(verificationId)
                .orElseThrow(() -> new ValidationException("Invalid or expired verification request"));
        if (verification.isConsumed() || verification.isVerified()) {
            throw new ValidationException("This Aadhaar verification has already been completed.");
        }
        if (verification.isFailed()) {
            throw new BusinessRuleException("This Aadhaar verification has failed. Please send a new Aadhaar OTP.");
        }
        if (verification.isExpired(clock.instant())) {
            throw new ValidationException(INVALID_CODE);
        }
        if (verification.getAttempts() >= MAX_AADHAAR_OTP_ATTEMPTS) {
            // Normally unreachable - the 3rd failure already marks it FAILED - but cheap to keep as a backstop.
            throw new BusinessRuleException("Too many invalid attempts. Please send a new Aadhaar OTP.");
        }
        verification.incrementAttempts();

        AadhaarVerifiedDetails details;
        try {
            details = aadhaarKycPort.verifyOtp(verification.getProviderReferenceId(), otp);
        } catch (BusinessRuleException e) {
            if (verification.getAttempts() >= MAX_AADHAAR_OTP_ATTEMPTS) {
                verification.markFailed();
            }
            verifications.save(verification);
            throw e;
        }

        if (details.dateOfBirth() == null) {
            throw failed(verification, "The Aadhaar e-KYC provider returned no date of birth. "
                    + "Please register this partner manually.");
        }
        if (!PartnerChecks.isAdult(details.dateOfBirth(), LocalDate.now(clock))) {
            throw failed(verification, PartnerChecks.UNDER_AGE_MESSAGE);
        }
        String fullName = details.fullName() == null ? "" : details.fullName().strip();
        if (fullName.isEmpty()) {
            throw failed(verification, "The Aadhaar e-KYC provider returned no name. Please register this partner manually.");
        }
        if (fullName.length() > MAX_FULL_NAME_LENGTH) {
            throw failed(verification, "The name on this Aadhaar is longer than " + MAX_FULL_NAME_LENGTH
                    + " characters. Please register this partner manually.");
        }
        verification.markVerified(clock.instant(), fullName, details.dateOfBirth());
        verifications.save(verification);

        UUID stateId = resolveStateId(details.stateName());
        UUID cityId = resolveCityId(stateId, details.districtName());
        return new PartnerAadhaarVerificationView(verification.getId(), fullName, details.dateOfBirth(),
                mapGender(details.gender()), details.gender(), details.fatherName(), details.addressLine1(),
                details.addressLine2(), details.pincode(), details.stateName(), stateId, details.districtName(),
                cityId);
    }

    // ---- step 5 ------------------------------------------------------------------------------------------

    /**
     * Creates the partner from the two proofs, in ONE transaction: the proofs are row-locked (SMS code first,
     * then e-KYC - always this order, so two registrations can never deadlock), checked, used by
     * {@code PartnerService.register} (all the usual duplicate checks, the default rule, the first history row),
     * and marked consumed. If anything fails, nothing is written and both proofs stay usable.
     *
     * <p>Locked values come from the server, never from the request: name and date of birth from the e-KYC,
     * the Aadhaar number from the e-KYC, the mobile number from the SMS code.</p>
     *
     * @throws BusinessRuleException (422) a proof is unknown, not verified, already used, or verified more than
     *                               60 minutes ago; or anything {@code PartnerService.register} refuses (422/409/400)
     */
    @Transactional
    public PartnerView register(RegisterPartnerFromEkycCommand command) {
        Instant now = clock.instant();
        PartnerMobileOtp otp = mobileOtps.findByIdForUpdate(command.mobileOtpId())
                .filter(found -> found.getPurpose() == PartnerOtpPurpose.INTAKE && found.isVerified())
                .orElseThrow(() -> new BusinessRuleException(
                        "The mobile number has not been verified. Please verify it with an SMS code first."));
        if (otp.isConsumed()) {
            throw new BusinessRuleException(
                    "This mobile verification has already been used. Please verify the mobile number again.");
        }
        if (isOutsideRegistrationWindow(otp.getVerifiedAt(), now)) {
            throw new BusinessRuleException("The mobile verification is more than 60 minutes old. "
                    + "Please verify the mobile number again.");
        }
        PartnerAadhaarVerification verification = verifications.findByIdForUpdate(command.aadhaarVerificationId())
                .filter(PartnerAadhaarVerification::isVerified)
                .orElseThrow(() -> new BusinessRuleException(
                        "The Aadhaar e-KYC has not been completed. Please verify the Aadhaar with an OTP first."));
        if (verification.isConsumed()) {
            throw new BusinessRuleException(
                    "This Aadhaar verification has already been used. Please verify the Aadhaar again.");
        }
        if (isOutsideRegistrationWindow(verification.getVerifiedAt(), now)) {
            throw new BusinessRuleException("The Aadhaar verification is more than 60 minutes old. "
                    + "Please verify the Aadhaar again.");
        }

        PartnerView partner = partnerService.register(new PartnerRegistration(
                verification.getVerifiedFullName(), verification.getVerifiedDateOfBirth(), command.gender(),
                command.fatherName(), otp.getMobileNumber(), otp.getVerifiedAt(), command.email(),
                command.workExperienceYears(), verification.getAadhaarNumber(), command.panNumber(),
                new PartnerRegistration.AadhaarEkycProof(verification.getVerifiedAt(),
                        verification.getProviderReferenceId()),
                command.permanentAddress(), command.currentAddress(), EKYC_REGISTRATION_REASON));

        // Both rows are managed by this transaction; the changes are written when it commits.
        otp.markConsumed(now, partner.id());
        verification.markConsumed(now, partner.id());
        return partner;
    }

    // ---- helpers ---------------------------------------------------------------------------------------

    /**
     * The provider's gender text mapped to the three values partners have. UIDAI uses M, F and T
     * (transgender); some providers spell them out. Anything else gives null, and the admin picks.
     */
    static PartnerGender mapGender(String providerGender) {
        if (providerGender == null) {
            return null;
        }
        return switch (providerGender.strip().toUpperCase(Locale.ROOT)) {
            case "M", "MALE" -> PartnerGender.MALE;
            case "F", "FEMALE" -> PartnerGender.FEMALE;
            case "T", "TRANSGENDER", "OTHER" -> PartnerGender.OTHER;
            default -> null;
        };
    }

    private boolean isOutsideRegistrationWindow(Instant verifiedAt, Instant now) {
        return verifiedAt.plus(REGISTRATION_WINDOW).isBefore(now);
    }

    /** Marks the check FAILED (which also wipes the Aadhaar number), saves it, and returns the error to throw. */
    private BusinessRuleException failed(PartnerAadhaarVerification verification, String message) {
        verification.markFailed();
        verifications.save(verification);
        return new BusinessRuleException(message);
    }

    /** Case-insensitive exact match against masterdata's states; null (never an error) when nothing matches. */
    private UUID resolveStateId(String stateName) {
        if (!StringUtils.hasText(stateName)) {
            return null;
        }
        return geographyLookup.listStates().stream()
                .filter(state -> state.name().equalsIgnoreCase(stateName.strip()))
                .map(StateSummary::id)
                .findFirst()
                .orElse(null);
    }

    /** The district matched against the state's cities (UIDAI has no "city", the district is the closest). */
    private UUID resolveCityId(UUID stateId, String districtName) {
        if (stateId == null || !StringUtils.hasText(districtName)) {
            return null;
        }
        return geographyLookup.listCities(stateId).stream()
                .filter(city -> city.name().equalsIgnoreCase(districtName.strip()))
                .map(CitySummary::id)
                .findFirst()
                .orElse(null);
    }

    private void requireWithinRateLimit(String key, int maxAttempts) {
        if (!rateLimiter.allow("partner-intake:" + key, maxAttempts, SEND_RATE_LIMIT_WINDOW)) {
            throw new BusinessRuleException("Too many attempts. Please try again later.");
        }
    }

    private String generateOtpCode() {
        StringBuilder code = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            code.append(random.nextInt(10));
        }
        return code.toString();
    }

    private static String truncate(String value, int maxLength) {
        return value == null || value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
