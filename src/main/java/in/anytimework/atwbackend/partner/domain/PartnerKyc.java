package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import in.anytimework.atwbackend.shared.security.PartnerEncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.util.UUID;

/**
 * A partner's identity numbers (spec 12.1: Aadhaar and PAN are mandatory). One row per partner, created
 * together with the partner.
 *
 * <p>{@code aadhaarNumber}/{@code panNumber} are encrypted at rest - <strong>the {@code @Convert} on each
 * field is what does it</strong>; the converter class alone encrypts nothing. {@code *Hash} is a one-way
 * HMAC ({@code PartnerIdentityNumberHasher}) used only for the duplicate check: both hashes are unique across
 * all partners ever, so one person can only ever be one partner.</p>
 *
 * <p>Two different kinds of "verified" live here:</p>
 * <ul>
 *   <li>{@link #verifiedAt}/{@link #verifiedByAdminId} - an admin pressed "Verify KYC" after checking the
 *       numbers. Approval needs this.</li>
 *   <li>{@link #aadhaarEkycVerifiedAt}/{@link #aadhaarEkycReference} - the Aadhaar number (together with the
 *       name and date of birth) was confirmed by a live Aadhaar e-KYC check at registration. It helps the
 *       admin, but does not replace "Verify KYC": the PAN still needs the admin's check.</li>
 * </ul>
 * <p>Verification is a fact about specific values: when they change, the old verification no longer proves
 * anything, so it is cleared ({@link #replaceNumbers}, {@link #clearAadhaarEkyc}).</p>
 */
@Getter
@Entity
@Table(name = "partner_kyc")
public class PartnerKyc extends BaseEntity {

    @Column(name = "partner_id", nullable = false, unique = true)
    private UUID partnerId;

    @Convert(converter = PartnerEncryptedStringConverter.class)
    @Column(name = "aadhaar_number", nullable = false, length = 255)
    private String aadhaarNumber;

    @Column(name = "aadhaar_number_hash", nullable = false, length = 64)
    private String aadhaarNumberHash;

    @Convert(converter = PartnerEncryptedStringConverter.class)
    @Column(name = "pan_number", nullable = false, length = 255)
    private String panNumber;

    @Column(name = "pan_number_hash", nullable = false, length = 64)
    private String panNumberHash;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "verified_by_admin_id")
    private UUID verifiedByAdminId;

    /** When a live Aadhaar e-KYC check confirmed the Aadhaar number; null for a manual registration. */
    @Column(name = "aadhaar_ekyc_verified_at")
    private Instant aadhaarEkycVerifiedAt;

    /** The e-KYC provider's reference for that check (for disputes with the provider). Set together with the time. */
    @Column(name = "aadhaar_ekyc_reference", length = 255)
    private String aadhaarEkycReference;

    protected PartnerKyc() {
        // required by JPA
    }

    public PartnerKyc(UUID partnerId, String aadhaarNumber, String aadhaarNumberHash, String panNumber,
                      String panNumberHash) {
        this.partnerId = partnerId;
        this.aadhaarNumber = aadhaarNumber;
        this.aadhaarNumberHash = aadhaarNumberHash;
        this.panNumber = panNumber;
        this.panNumberHash = panNumberHash;
    }

    /**
     * Replaces both numbers. Compares by hash (the same normalized value always gives the same hash), so
     * re-sending the numbers already on file changes nothing and keeps the verification. A new Aadhaar number
     * also loses the e-KYC mark (e-KYC proved the old one); a new PAN alone keeps it.
     *
     * @return true when at least one number really changed (and the admin's verification was therefore cleared)
     */
    public boolean replaceNumbers(String aadhaarNumber, String aadhaarNumberHash, String panNumber, String panNumberHash) {
        boolean aadhaarChanged = !aadhaarNumberHash.equals(this.aadhaarNumberHash);
        boolean panChanged = !panNumberHash.equals(this.panNumberHash);
        if (!aadhaarChanged && !panChanged) {
            return false;
        }
        if (aadhaarChanged) {
            clearAadhaarEkyc();
        }
        this.aadhaarNumber = aadhaarNumber;
        this.aadhaarNumberHash = aadhaarNumberHash;
        this.panNumber = panNumber;
        this.panNumberHash = panNumberHash;
        this.verifiedAt = null;
        this.verifiedByAdminId = null;
        return true;
    }

    public void markVerified(UUID adminId, Instant verifiedAt) {
        this.verifiedByAdminId = adminId;
        this.verifiedAt = verifiedAt;
    }

    public boolean isVerified() {
        return verifiedAt != null;
    }

    // S4-PARKED-NOTE: partner documents (slice 4) are parked - see docs/partner-module-guide.md section 7.
    // S4-PARKED /**
    // S4-PARKED  * Removes the admin's verification - used when a PAN or Aadhaar document file is replaced or removed, because
    // S4-PARKED  * the old check proved nothing about the new file. The e-KYC mark is kept: it proves the number, not a photo.
    // S4-PARKED  *
    // S4-PARKED  * @return true when there was a verification to remove
    // S4-PARKED  */
    // S4-PARKED public boolean clearVerification() {
    // S4-PARKED     if (verifiedAt == null) {
    // S4-PARKED         return false;
    // S4-PARKED     }
    // S4-PARKED     this.verifiedAt = null;
    // S4-PARKED     this.verifiedByAdminId = null;
    // S4-PARKED     return true;
    // S4-PARKED }

    /** The Aadhaar number was confirmed by a live e-KYC check at {@code verifiedAt}. */
    public void markAadhaarVerifiedByEkyc(Instant verifiedAt, String providerReference) {
        this.aadhaarEkycVerifiedAt = verifiedAt;
        this.aadhaarEkycReference = providerReference;
    }

    /**
     * Removes the e-KYC mark - used when the Aadhaar number, the name or the date of birth is edited later.
     * The admin's own verification ({@link #verifiedAt}) is untouched.
     *
     * @return true when there was a mark to remove
     */
    public boolean clearAadhaarEkyc() {
        if (aadhaarEkycVerifiedAt == null) {
            return false;
        }
        this.aadhaarEkycVerifiedAt = null;
        this.aadhaarEkycReference = null;
        return true;
    }

    public boolean isAadhaarVerifiedByEkyc() {
        return aadhaarEkycVerifiedAt != null;
    }
}
