package in.anytimework.atwbackend.shared.security;

import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Deterministic HMAC-SHA256 of a partner identity number (Aadhaar/PAN), used only for the "one person can
 * only ever be one partner" duplicate check ({@code PartnerKyc.aadhaarNumberHash}/{@code panNumberHash})
 * without ever decrypting the stored values to search them. Same algorithm and normalization as
 * {@link CompanyIdentityNumberHasher}, keyed with the partner-PII key - for the same reason that class gives:
 * {@link IdentityNumberHasher} is hard-wired to the worker key, and reusing another dataset's key is exactly
 * what the one-key-per-dataset design forbids.
 */
@Component
public class PartnerIdentityNumberHasher {

    private final SecretKeySpec key;

    PartnerIdentityNumberHasher(PartnerPiiEncryptionProperties properties) {
        this.key = new SecretKeySpec(Base64.getDecoder().decode(properties.key()), "HmacSHA256");
    }

    public String hash(String identityNumber) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            byte[] digest = mac.doFinal(normalize(identityNumber).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to hash identity number", e);
        }
    }

    private static String normalize(String identityNumber) {
        return identityNumber == null ? "" : identityNumber.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }
}
