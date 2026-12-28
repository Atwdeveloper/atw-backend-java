package in.anytimework.atwbackend.shared.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the independently-keyed {@link PiiEncryptor} instances: one for platform-staff PII
 * (identity module - Aadhaar/PAN/UAN/PF/ESIC, bank account number, address lines), one for worker PII
 * (same categories, but a dataset that will vastly outscale staff records in both row count and
 * external exposure), one for company PII (GST/PAN), and one for partner PII (Aadhaar/PAN, bank account
 * number). Keeping them on separate keys limits the blast radius of any one key being compromised to
 * just that one dataset.
 */
@Configuration
public class PiiEncryptionConfig {

    @Bean
    public PiiEncryptor identityPiiEncryptor(PiiEncryptionProperties properties) {
        return new PiiEncryptor(properties.key(), "atw.security.pii-encryption.key");
    }

    @Bean
    public PiiEncryptor workerPiiEncryptor(WorkerPiiEncryptionProperties properties) {
        return new PiiEncryptor(properties.key(), "atw.security.worker-pii-encryption.key");
    }

    @Bean
    public PiiEncryptor companyPiiEncryptor(CompanyPiiEncryptionProperties properties) {
        return new PiiEncryptor(properties.key(), "atw.security.company-pii-encryption.key");
    }

    /** Fourth dataset, added with the partner module: partner Aadhaar/PAN and bank account numbers. */
    @Bean
    public PiiEncryptor partnerPiiEncryptor(PartnerPiiEncryptionProperties properties) {
        return new PiiEncryptor(properties.key(), "atw.security.partner-pii-encryption.key");
    }
}
