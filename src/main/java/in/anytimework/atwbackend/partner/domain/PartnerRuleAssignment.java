package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * "From {@link #effectiveFrom} on, this partner earns under commission rule X." Effective-dated like
 * the old {@code PayrollRate} (dropped by V70): the partner's rule on a date D is the latest ACTIVE row with
 * {@code effectiveFrom <= D}, so a future change simply starts applying on its date - no scheduled job.
 *
 * <p>Rows are never edited or deleted. A change that has not started yet can be cancelled
 * ({@link #cancel}: status INACTIVE plus who/when/why), which makes it stop counting. Every partner gets one
 * row at registration (the default rule, from the registration date), so there is always a rule.</p>
 */
@Getter
@Entity
@Table(name = "partner_rule_assignment")
public class PartnerRuleAssignment extends BaseEntity {

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "commission_rule_id", nullable = false)
    private UUID commissionRuleId;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    /** ACTIVE = counts; INACTIVE = cancelled before it started. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    @Column(name = "reason", length = 500)
    private String reason;

    /** Null when the system assigned it without an admin in the request (never happens through the API today). */
    @Column(name = "assigned_by_admin_id")
    private UUID assignedByAdminId;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancelled_by_admin_id")
    private UUID cancelledByAdminId;

    @Column(name = "cancel_reason", length = 500)
    private String cancelReason;

    protected PartnerRuleAssignment() {
        // required by JPA
    }

    public PartnerRuleAssignment(UUID partnerId, UUID commissionRuleId, LocalDate effectiveFrom, String reason,
                                 UUID assignedByAdminId) {
        this.partnerId = partnerId;
        this.commissionRuleId = commissionRuleId;
        this.effectiveFrom = effectiveFrom;
        this.reason = reason;
        this.assignedByAdminId = assignedByAdminId;
        this.status = ActiveStatus.ACTIVE;
    }

    public void cancel(String cancelReason, UUID cancelledByAdminId, Instant cancelledAt) {
        this.status = ActiveStatus.INACTIVE;
        this.cancelReason = cancelReason;
        this.cancelledByAdminId = cancelledByAdminId;
        this.cancelledAt = cancelledAt;
    }
}
