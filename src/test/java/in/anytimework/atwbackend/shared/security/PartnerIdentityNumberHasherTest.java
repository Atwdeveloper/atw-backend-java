package in.anytimework.atwbackend.shared.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure unit tests for {@link PartnerIdentityNumberHasher} - the normalization half of the partner module's
 * "one Aadhaar/PAN = one partner, ever" guarantee (enforced by {@code PartnerKycService} and backstopped by
 * the unique indexes in {@code V68__partner.sql}). Mirrors {@link CompanyIdentityNumberHasherTest}.
 */
class PartnerIdentityNumberHasherTest {

    private static final String PARTNER_KEY = "FIIckXcG0RhyOCbNCMB0PuW04KWk4NnabLpq+8SV1IU=";
    private static final String A_DIFFERENT_KEY = "7nBrMK/+GM788wVVkUZwdNer7rip96OMkEwpMSg47mA=";

    private final PartnerIdentityNumberHasher hasher =
            new PartnerIdentityNumberHasher(new PartnerPiiEncryptionProperties(PARTNER_KEY));

    @Test
    void hash_isDeterministic_forTheSameInput() {
        assertThat(hasher.hash("ABCPE1234F")).isEqualTo(hasher.hash("ABCPE1234F"));
    }

    @Test
    void hash_isCaseAndWhitespaceInsensitive() {
        String canonical = hasher.hash("ABCPE1234F");
        assertThat(hasher.hash("abcpe1234f")).isEqualTo(canonical);
        assertThat(hasher.hash(" ABCPE1234F ")).isEqualTo(canonical);
        assertThat(hasher.hash("ABCPE 1234 F")).isEqualTo(canonical);
    }

    @Test
    void hash_differsForDifferentInputs() {
        assertThat(hasher.hash("234567890123")).isNotEqualTo(hasher.hash("234567890124"));
    }

    @Test
    void hash_isIndependentOfAnotherDatasetsKey() {
        PartnerIdentityNumberHasher otherKey =
                new PartnerIdentityNumberHasher(new PartnerPiiEncryptionProperties(A_DIFFERENT_KEY));
        assertThat(hasher.hash("ABCPE1234F")).isNotEqualTo(otherKey.hash("ABCPE1234F"));
    }
}
