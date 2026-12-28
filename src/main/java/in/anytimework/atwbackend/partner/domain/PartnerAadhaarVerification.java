package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import in.anytimework.atwbackend.shared.security.PartnerEncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One Aadhaar e-KYC attempt for a partner registration: the Aadhaar OTP was sent through the kyc module's
 * {@code AadhaarKycPort}, and - once the right OTP is entered - UIDAI's verified name and date of birth are
 * kept here until the registration copies them into {@link Partner} (where they are then locked).
 *
 * <p><strong>Short-lived staging data, not a permanent record.</strong> The Aadhaar number is encrypted
 * ({@code @Convert} - the converter class alone encrypts nothing) and is wiped as soon as the attempt
 * {@linkplain #markFailed fails} or is {@linkplain #markConsumed used}; the locked name and date of birth are
 * wiped on use too. What stays is the audit trail: the hash, the provider reference, the times, and which
 * partner used it. Gender, father's name and address are never stored here - they are only returned to the
 * admin's form, which may change them.</p>
 */
@Getter
@Entity
@Table(name = "partner_aadhaar_verification")
public class PartnerAadhaarVerification extends BaseEntity {

    /** Null once wiped (failed or used). */
    @Convert(converter = PartnerEncryptedStringConverter.class)
    @Column(name = "aadhaar_number", length = 255)
    private String aadhaarNumber;

    @Column(name = "aadhaar_number_hash", nullable = false, length = 64)
    private String aadhaarNumberHash;

    /** The e-KYC provider's id for this check - needed to verify the OTP, and kept for disputes with the provider. */
    @Column(name = "provider_reference_id", nullable = false, length = 255)
    private String providerReferenceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private PartnerAadhaarVerificationStatus status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "consent_given_at", nullable = false)
    private Instant consentGivenAt;

    @Column(name = "consent_ip", length = 45)
    private String consentIp;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "verified_full_name", length = 150)
    private String verifiedFullName;

    @Column(name = "verified_date_of_birth")
    private LocalDate verifiedDateOfBirth;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "consumed_by_partner_id")
    private UUID consumedByPartnerId;

    protected PartnerAadhaarVerification() {
        // required by JPA
    }

    public PartnerAadhaarVerification(String aadhaarNumber, String aadhaarNumberHash, String providerReferenceId,
                                      Instant expiresAt, Instant consentGivenAt, String consentIp) {
        this.aadhaarNumber = aadhaarNumber;
        this.aadhaarNumberHash = aadhaarNumberHash;
        this.providerReferenceId = providerReferenceId;
        this.status = PartnerAadhaarVerificationStatus.OTP_SENT;
        this.expiresAt = expiresAt;
        this.attempts = 0;
        this.consentGivenAt = consentGivenAt;
        this.consentIp = consentIp;
    }

    /** The OTP may no longer be entered. Exactly at {@code expiresAt} it still counts as valid. */
    public boolean isExpired(Instant now) {
        return expiresAt.isBefore(now);
    }

    public boolean isVerified() {
        return status == PartnerAadhaarVerificationStatus.VERIFIED;
    }

    public boolean isFailed() {
        return status == PartnerAadhaarVerificationStatus.FAILED;
    }

    public boolean isConsumed() {
        return consumedAt != null;
    }

    public void incrementAttempts() {
        this.attempts++;
    }

    /** Final: a new Aadhaar OTP must be sent. The Aadhaar number is wiped - it is no longer needed. */
    public void markFailed() {
        this.status = PartnerAadhaarVerificationStatus.FAILED;
        this.aadhaarNumber = null;
    }

    public void markVerified(Instant now, String fullName, LocalDate dateOfBirth) {
        this.status = PartnerAadhaarVerificationStatus.VERIFIED;
        this.verifiedAt = now;
        this.verifiedFullName = fullName;
        this.verifiedDateOfBirth = dateOfBirth;
    }

    /**
     * Records which partner the registration created and wipes the staged personal data: by now the partner
     * row holds the name and date of birth, and partner_kyc holds its own encrypted copy of the Aadhaar number.
     */
    public void markConsumed(Instant now, UUID partnerId) {
        this.consumedAt = now;
        this.consumedByPartnerId = partnerId;
        this.aadhaarNumber = null;
        this.verifiedFullName = null;
        this.verifiedDateOfBirth = null;
    }
}
