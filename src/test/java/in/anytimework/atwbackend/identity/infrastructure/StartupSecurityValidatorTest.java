package in.anytimework.atwbackend.identity.infrastructure;

import in.anytimework.atwbackend.identity.application.AdminBootstrapProperties;
import in.anytimework.atwbackend.identity.application.AdminSecurityProperties;
import in.anytimework.atwbackend.shared.security.CompanyPiiEncryptionProperties;
import in.anytimework.atwbackend.shared.security.PartnerPiiEncryptionProperties;
import in.anytimework.atwbackend.shared.security.PiiEncryptionProperties;
import in.anytimework.atwbackend.shared.security.WorkerPiiEncryptionProperties;
import in.anytimework.atwbackend.shared.security.jwt.JwtProperties;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the strict outside-local/test checks (the PII encryption key and the
 * otp-in-response shortcut, added alongside the JWT secret / bootstrap password checks). local/test
 * themselves short-circuit before any of this runs - every other test in this codebase runs under
 * "test" and never reaches these checks - so this simulates "neither profile active" to exercise
 * them directly.
 */
class StartupSecurityValidatorTest {

    private static final String VALID_JWT_SECRET = "a-sufficiently-long-and-unique-production-jwt-secret-value";
    private static final String VALID_PII_KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final WorkerPiiEncryptionProperties VALID_WORKER_PII =
            new WorkerPiiEncryptionProperties(Base64.getEncoder().encodeToString(new byte[32]));
    private static final CompanyPiiEncryptionProperties VALID_COMPANY_PII =
            new CompanyPiiEncryptionProperties(Base64.getEncoder().encodeToString(new byte[32]));
    private static final PartnerPiiEncryptionProperties VALID_PARTNER_PII =
            new PartnerPiiEncryptionProperties(Base64.getEncoder().encodeToString(new byte[32]));

    private final Environment environment = mock(Environment.class);
    private final AdminBootstrapProperties bootstrapProperties =
            new AdminBootstrapProperties(false, null, null, null, null);

    private StartupSecurityValidator validator(PiiEncryptionProperties pii, AdminSecurityProperties admin) {
        return validator(pii, VALID_WORKER_PII, VALID_COMPANY_PII, admin);
    }

    private StartupSecurityValidator validator(PiiEncryptionProperties pii, WorkerPiiEncryptionProperties workerPii,
                                               AdminSecurityProperties admin) {
        return validator(pii, workerPii, VALID_COMPANY_PII, admin);
    }

    private StartupSecurityValidator validator(PiiEncryptionProperties pii, WorkerPiiEncryptionProperties workerPii,
                                               CompanyPiiEncryptionProperties companyPii, AdminSecurityProperties admin) {
        return validator(pii, workerPii, companyPii, VALID_PARTNER_PII, admin);
    }

    private StartupSecurityValidator validator(PiiEncryptionProperties pii, WorkerPiiEncryptionProperties workerPii,
                                               CompanyPiiEncryptionProperties companyPii,
                                               PartnerPiiEncryptionProperties partnerPii, AdminSecurityProperties admin) {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        JwtProperties jwt = new JwtProperties(VALID_JWT_SECRET, Duration.ofMinutes(15), Duration.ofDays(7), "atw-backend");
        return new StartupSecurityValidator(environment, jwt, bootstrapProperties, pii, workerPii, companyPii,
                partnerPii, admin);
    }

    /** Simulates the "dev" profile being active - and only "dev", not local/test too. */
    private StartupSecurityValidator devProfileValidator(PiiEncryptionProperties pii, AdminSecurityProperties admin) {
        Environment devEnvironment = mock(Environment.class);
        when(devEnvironment.acceptsProfiles(any(Profiles.class)))
                .thenAnswer(invocation -> ((Profiles) invocation.getArgument(0)).matches("dev"::equals));
        JwtProperties jwt = new JwtProperties(VALID_JWT_SECRET, Duration.ofMinutes(15), Duration.ofDays(7), "atw-backend");
        return new StartupSecurityValidator(devEnvironment, jwt, bootstrapProperties, pii, VALID_WORKER_PII,
                VALID_COMPANY_PII, VALID_PARTNER_PII, admin);
    }

    private static AdminSecurityProperties adminSecurity(boolean otpInResponse) {
        return adminSecurity(otpInResponse, null);
    }

    private static AdminSecurityProperties adminSecurity(boolean otpInResponse, String fixedOtp) {
        return new AdminSecurityProperties(true, Duration.ofMinutes(10), 6, 5, Duration.ofSeconds(60), 3, 5,
                Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3), otpInResponse, fixedOtp);
    }

    @Test
    void allValid_doesNotThrow() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), adminSecurity(false));
        assertThatCode(() -> v.run(null)).doesNotThrowAnyException();
    }

    @Test
    void missingPiiKey_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(null), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_PII_ENCRYPTION_KEY");
    }

    @Test
    void piiKeyWrongByteLength_throws() {
        String tooShort = Base64.getEncoder().encodeToString(new byte[16]);
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(tooShort), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void piiKeyEqualsKnownLocalLiteral_throws() {
        StartupSecurityValidator v = validator(
                new PiiEncryptionProperties("aMgtn19OYBxgsWujXQpe/YjMiaigx0E7r0DXa3kKrRQ="), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("publicly-committed local-dev value");
    }

    @Test
    void piiKeyNotValidBase64_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties("not-valid-base64!!"), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingWorkerPiiKey_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY),
                new WorkerPiiEncryptionProperties(null), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("WORKER_PII_ENCRYPTION_KEY");
    }

    @Test
    void workerPiiKeyWrongByteLength_throws() {
        String tooShort = Base64.getEncoder().encodeToString(new byte[16]);
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY),
                new WorkerPiiEncryptionProperties(tooShort), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void workerPiiKeyEqualsKnownLocalLiteral_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY),
                new WorkerPiiEncryptionProperties("c8ZWWQX6uaMDrKhuKJU8cwyz80sraP4EdBWcKfHZ4WM="), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("publicly-committed local-dev value");
    }

    @Test
    void workerPiiKeyNotValidBase64_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY),
                new WorkerPiiEncryptionProperties("not-valid-base64!!"), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void workerPiiKeyEqualsIdentityKey_doesNotThrow() {
        // Confirms the two keys are validated independently - reusing the (valid) identity key value
        // for the worker key is not itself flagged as the known-local-literal case.
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY),
                new WorkerPiiEncryptionProperties(VALID_PII_KEY), adminSecurity(false));
        assertThatCode(() -> v.run(null)).doesNotThrowAnyException();
    }

    // ---- company PII key (added alongside the company module - CompanyPiiEncryptionProperties) ----

    @Test
    void missingCompanyPiiKey_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), VALID_WORKER_PII,
                new CompanyPiiEncryptionProperties(null), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("COMPANY_PII_ENCRYPTION_KEY");
    }

    @Test
    void companyPiiKeyWrongByteLength_throws() {
        String tooShort = Base64.getEncoder().encodeToString(new byte[16]);
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), VALID_WORKER_PII,
                new CompanyPiiEncryptionProperties(tooShort), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void companyPiiKeyEqualsKnownLocalLiteral_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), VALID_WORKER_PII,
                new CompanyPiiEncryptionProperties("Kwb3C/mwniu9+FHglHDYdXObxrzBILTeSIncV96oCsQ="), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("publicly-committed local-dev value");
    }

    @Test
    void companyPiiKeyNotValidBase64_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), VALID_WORKER_PII,
                new CompanyPiiEncryptionProperties("not-valid-base64!!"), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void companyPiiKeyEqualsIdentityKey_doesNotThrow() {
        // Same independent-validation guarantee as workerPiiKeyEqualsIdentityKey_doesNotThrow, for the
        // third (company) key.
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), VALID_WORKER_PII,
                new CompanyPiiEncryptionProperties(VALID_PII_KEY), adminSecurity(false));
        assertThatCode(() -> v.run(null)).doesNotThrowAnyException();
    }

    // ---- partner PII key (added alongside the partner module - PartnerPiiEncryptionProperties) ----

    @Test
    void missingPartnerPiiKey_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), VALID_WORKER_PII,
                VALID_COMPANY_PII, new PartnerPiiEncryptionProperties(null), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PARTNER_PII_ENCRYPTION_KEY");
    }

    @Test
    void partnerPiiKeyWrongByteLength_throws() {
        String tooShort = Base64.getEncoder().encodeToString(new byte[16]);
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), VALID_WORKER_PII,
                VALID_COMPANY_PII, new PartnerPiiEncryptionProperties(tooShort), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void partnerPiiKeyEqualsKnownLocalLiteral_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), VALID_WORKER_PII,
                VALID_COMPANY_PII, new PartnerPiiEncryptionProperties("aWoBH6NgeC9evzcq/+oIf5wx494zMCL/vUjyVSADY5g="),
                adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("publicly-committed local-dev value");
    }

    @Test
    void partnerPiiKeyNotValidBase64_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), VALID_WORKER_PII,
                VALID_COMPANY_PII, new PartnerPiiEncryptionProperties("not-valid-base64!!"), adminSecurity(false));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void otpInResponseEnabled_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), adminSecurity(true));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("otp-in-response");
    }

    @Test
    void fixedOtpSetOutsideDevProfile_throws() {
        StartupSecurityValidator v = validator(new PiiEncryptionProperties(VALID_PII_KEY), adminSecurity(false, "123456"));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_FIXED_OTP")
                .hasMessageContaining("\"dev\"");
    }

    @Test
    void fixedOtpValidUnderDevProfile_doesNotThrow() {
        StartupSecurityValidator v = devProfileValidator(new PiiEncryptionProperties(VALID_PII_KEY), adminSecurity(false, "123456"));
        assertThatCode(() -> v.run(null)).doesNotThrowAnyException();
    }

    @Test
    void fixedOtpWrongLengthUnderDevProfile_throws() {
        StartupSecurityValidator v = devProfileValidator(new PiiEncryptionProperties(VALID_PII_KEY), adminSecurity(false, "12345"));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("6 numeric digits");
    }

    @Test
    void fixedOtpNonNumericUnderDevProfile_throws() {
        StartupSecurityValidator v = devProfileValidator(new PiiEncryptionProperties(VALID_PII_KEY), adminSecurity(false, "12345a"));
        assertThatThrownBy(() -> v.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("numeric digits");
    }
}
