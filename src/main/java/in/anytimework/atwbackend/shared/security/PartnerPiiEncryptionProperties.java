package in.anytimework.atwbackend.shared.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Key for encrypting partner PII at rest (Aadhaar, PAN and bank account numbers), bound from
 * {@code atw.security.partner-pii-encryption.key}. Base64-encoded, must decode to exactly 32 bytes
 * (AES-256). A fourth, independent key next to {@link PiiEncryptionProperties} (staff),
 * {@link WorkerPiiEncryptionProperties} (workers) and {@link CompanyPiiEncryptionProperties} (companies) -
 * same blast-radius reasoning: a compromise of one key never also exposes another dataset. No insecure
 * fallback outside local/test - see {@code StartupSecurityValidator}, which checks it exactly like the
 * other three PII keys.
 */
@ConfigurationProperties(prefix = "atw.security.partner-pii-encryption")
public record PartnerPiiEncryptionProperties(String key) {
}
