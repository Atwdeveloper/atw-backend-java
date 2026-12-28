package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.util.UUID;

/**
 * One SMS code proving that someone has the phone with this mobile number. Only a one-way hash of the code
 * is stored, never the code itself.
 *
 * <p>Life of a row: <em>sent</em> (valid for 10 minutes, at most 5 tries) -> <em>verified</em> (the right
 * code was entered) -> <em>consumed</em> (one registration used it, recording which partner). A verified
 * code can be consumed once only; the 60-minute "use it soon" rule lives in {@code PartnerIntakeService}.</p>
 *
 * <p>Same idea as the worker module's {@code WorkerMobileOtp}, but partner-owned (its own table, linked to
 * {@code partner}) and two-step: worker's code is "consumed" the moment it is verified, so nothing ties it
 * to the worker created afterwards. Here the registration itself must present a verified, unused code.</p>
 */
@Getter
@Entity
@Table(name = "partner_mobile_otp")
public class PartnerMobileOtp extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, length = 20)
    private PartnerOtpPurpose purpose;

    @Column(name = "mobile_number", nullable = false, length = 20)
    private String mobileNumber;

    @Column(name = "code_hash", nullable = false, length = 100)
    private String codeHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "consumed_by_partner_id")
    private UUID consumedByPartnerId;

    protected PartnerMobileOtp() {
        // required by JPA
    }

    public PartnerMobileOtp(PartnerOtpPurpose purpose, String mobileNumber, String codeHash, Instant expiresAt) {
        this.purpose = purpose;
        this.mobileNumber = mobileNumber;
        this.codeHash = codeHash;
        this.expiresAt = expiresAt;
        this.attempts = 0;
    }

    /** The code may no longer be entered. Exactly at {@code expiresAt} it still counts as valid. */
    public boolean isExpired(Instant now) {
        return expiresAt.isBefore(now);
    }

    public boolean isVerified() {
        return verifiedAt != null;
    }

    public boolean isConsumed() {
        return consumedAt != null;
    }

    public void incrementAttempts() {
        this.attempts++;
    }

    public void markVerified(Instant now) {
        this.verifiedAt = now;
    }

    public void markConsumed(Instant now, UUID partnerId) {
        this.consumedAt = now;
        this.consumedByPartnerId = partnerId;
    }
}
