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
import java.util.Objects;
import java.util.UUID;

/**
 * Where a partner's commission payouts will go (payouts themselves arrive in Phase 2). One account per
 * partner, same simplification as {@code WorkerBankDetail}. Only the account number is encrypted (the
 * {@code @Convert} below); holder name, bank name and IFSC are not secret enough to need it.
 *
 * <p>Spec 12.1: after any change to the details, payouts are held for 24 hours ({@link #payoutHoldUntil}),
 * so a hijacked account change cannot be paid out instantly. Any change also clears the verification.</p>
 */
@Getter
@Entity
@Table(name = "partner_bank_detail")
public class PartnerBankDetail extends BaseEntity {

    @Column(name = "partner_id", nullable = false, unique = true)
    private UUID partnerId;

    @Column(name = "account_holder_name", nullable = false, length = 150)
    private String accountHolderName;

    @Column(name = "bank_name", nullable = false, length = 150)
    private String bankName;

    @Convert(converter = PartnerEncryptedStringConverter.class)
    @Column(name = "account_number", nullable = false, length = 255)
    private String accountNumber;

    @Column(name = "ifsc_code", nullable = false, length = 15)
    private String ifscCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_method", length = 20)
    private PartnerBankVerificationMethod verificationMethod;

    /** The bank-verification provider's reference for a PENNY_DROP check (audit trail); null for PASSBOOK. */
    @Column(name = "verification_ref", length = 255)
    private String verificationRef;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "verified_by_admin_id")
    private UUID verifiedByAdminId;

    @Column(name = "payout_hold_until", nullable = false)
    private Instant payoutHoldUntil;

    protected PartnerBankDetail() {
        // required by JPA
    }

    public PartnerBankDetail(UUID partnerId, String accountHolderName, String bankName, String accountNumber,
                             String ifscCode, Instant payoutHoldUntil) {
        this.partnerId = partnerId;
        this.accountHolderName = accountHolderName;
        this.bankName = bankName;
        this.accountNumber = accountNumber;
        this.ifscCode = ifscCode;
        this.payoutHoldUntil = payoutHoldUntil;
    }

    /**
     * Replaces the details. Re-sending exactly what is on file changes nothing (keeps the verification and the
     * current hold); any real change clears the verification and restarts the payout hold.
     *
     * @return true when something really changed
     */
    public boolean replaceDetails(String accountHolderName, String bankName, String accountNumber, String ifscCode,
                                  Instant newPayoutHoldUntil) {
        boolean changed = !Objects.equals(this.accountHolderName, accountHolderName)
                || !Objects.equals(this.bankName, bankName)
                || !Objects.equals(this.accountNumber, accountNumber)
                || !Objects.equals(this.ifscCode, ifscCode);
        if (!changed) {
            return false;
        }
        this.accountHolderName = accountHolderName;
        this.bankName = bankName;
        this.accountNumber = accountNumber;
        this.ifscCode = ifscCode;
        this.payoutHoldUntil = newPayoutHoldUntil;
        this.verificationMethod = null;
        this.verificationRef = null;
        this.verifiedAt = null;
        this.verifiedByAdminId = null;
        return true;
    }

    public void markVerified(PartnerBankVerificationMethod method, String verificationRef, UUID adminId,
                             Instant verifiedAt) {
        this.verificationMethod = method;
        this.verificationRef = verificationRef;
        this.verifiedByAdminId = adminId;
        this.verifiedAt = verifiedAt;
    }

    public boolean isVerified() {
        return verifiedAt != null;
    }

    // S4-PARKED-NOTE: partner documents (slice 4) are parked - see docs/partner-module-guide.md section 7.
    // S4-PARKED /**
    // S4-PARKED  * Removes a PASSBOOK verification - used when the passbook / cancelled-cheque file is replaced or removed. A
    // S4-PARKED  * PENNY_DROP verification never depended on that file, so it stays.
    // S4-PARKED  *
    // S4-PARKED  * @return true when a passbook verification was removed
    // S4-PARKED  */
    // S4-PARKED public boolean clearPassbookVerification() {
    // S4-PARKED     if (verifiedAt == null || verificationMethod != PartnerBankVerificationMethod.PASSBOOK) {
    // S4-PARKED         return false;
    // S4-PARKED     }
    // S4-PARKED     this.verificationMethod = null;
    // S4-PARKED     this.verificationRef = null;
    // S4-PARKED     this.verifiedAt = null;
    // S4-PARKED     this.verifiedByAdminId = null;
    // S4-PARKED     return true;
    // S4-PARKED }
}
