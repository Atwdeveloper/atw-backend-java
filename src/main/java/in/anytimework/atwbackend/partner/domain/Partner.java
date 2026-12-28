package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

/**
 * A partner: one individual person who onboards companies and workers for ATW and earns a commission on
 * them (spec section 12). Their satellites each live in their own table - {@link PartnerAddress},
 * {@link PartnerKyc}, {@link PartnerBankDetail}, {@link PartnerStatusHistory}, {@link PartnerRuleAssignment} -
 * the same split as {@code Company}/{@code Worker}.
 *
 * <p>There is no soft delete: commission history will point at partners, so they are never deleted.
 * {@link PartnerStatus#REJECTED} and {@link PartnerStatus#TERMINATED} are the end states instead.</p>
 *
 * <p>The status rules live in {@code PartnerStatusService}; this entity only records a change that was
 * already validated there. The same goes for "at least 18 years old" ({@code PartnerChecks.requireAdult}).</p>
 */
@Getter
@Entity
@Table(name = "partner")
public class Partner extends BaseEntity {

    @Column(name = "partner_code", nullable = false, unique = true, length = 20)
    private String partnerCode;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(name = "date_of_birth", nullable = false)
    private LocalDate dateOfBirth;

    @Enumerated(EnumType.STRING)
    @Column(name = "gender", nullable = false, length = 10)
    private PartnerGender gender;

    /** Optional. From Aadhaar e-KYC it is UIDAI's "care of" text, e.g. "S/O: Ramesh Patel" (the admin may edit it). */
    @Column(name = "father_name", length = 150)
    private String fatherName;

    @Column(name = "mobile_number", nullable = false, length = 20)
    private String mobileNumber;

    /** When the mobile number was proven by an SMS OTP (Aadhaar e-KYC registration). Cleared when it changes. */
    @Column(name = "mobile_verified_at")
    private Instant mobileVerifiedAt;

    /** Optional. Always lowercase when present (DB CHECK) and unique among partners who are not TERMINATED. */
    @Column(name = "email", length = 320)
    private String email;

    @Column(name = "work_experience_years")
    private Integer workExperienceYears;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private PartnerStatus status;

    /** Reason given with the latest status change; the full trail is in {@link PartnerStatusHistory}. */
    @Column(name = "status_reason", length = 500)
    private String statusReason;

    /** First approval time - set once, never changed afterwards (not even by suspend/reinstate). */
    @Column(name = "approved_at")
    private Instant approvedAt;

    protected Partner() {
        // required by JPA
    }

    public Partner(String partnerCode, String fullName, LocalDate dateOfBirth, PartnerGender gender, String fatherName,
                   String mobileNumber, String email, Integer workExperienceYears) {
        this.partnerCode = partnerCode;
        this.fullName = fullName;
        this.dateOfBirth = dateOfBirth;
        this.gender = gender;
        this.fatherName = fatherName;
        this.mobileNumber = mobileNumber;
        this.email = email;
        this.workExperienceYears = workExperienceYears;
        this.status = PartnerStatus.PENDING_APPROVAL;
    }

    /** The mobile number was proven by an SMS OTP at {@code verifiedAt}. */
    public void markMobileVerified(Instant verifiedAt) {
        this.mobileVerifiedAt = verifiedAt;
    }

    /**
     * Full replace of the profile fields. A different mobile number clears {@link #mobileVerifiedAt}: the OTP
     * proved the old number, not the new one.
     */
    public void updateProfile(String fullName, LocalDate dateOfBirth, PartnerGender gender, String fatherName,
                              String mobileNumber, String email, Integer workExperienceYears) {
        if (!Objects.equals(this.mobileNumber, mobileNumber)) {
            this.mobileVerifiedAt = null;
        }
        this.fullName = fullName;
        this.dateOfBirth = dateOfBirth;
        this.gender = gender;
        this.fatherName = fatherName;
        this.mobileNumber = mobileNumber;
        this.email = email;
        this.workExperienceYears = workExperienceYears;
    }

    /** Records an already-validated status change. The first move to ACTIVE stamps {@link #approvedAt}. */
    public void changeStatus(PartnerStatus newStatus, String reason, Instant changedAt) {
        this.status = newStatus;
        this.statusReason = reason;
        if (newStatus == PartnerStatus.ACTIVE && this.approvedAt == null) {
            this.approvedAt = changedAt;
        }
    }
}
