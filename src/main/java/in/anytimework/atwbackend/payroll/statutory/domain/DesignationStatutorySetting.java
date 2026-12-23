package in.anytimework.atwbackend.payroll.statutory.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.LocalDate;
import java.util.UUID;

/**
 * One statutory category switched On or Off for one designation from a date (plan §4.2 condition 3, V72). "No row =
 * On": a designation follows every category unless a row in force on the date says Off. Rows are never edited: a
 * change is a new row from a future date, and a row still ahead of its date can be cancelled
 * ({@link StatutoryVersionStatus#CANCELLED}, kept for the audit trail).
 *
 * <p>{@code designationId} points at masterdata's designation by plain id (masterdata never depends on payroll, §18 K);
 * the database deletes the rows with the designation.</p>
 */
@Getter
@Entity
@Table(name = "designation_statutory_setting")
public class DesignationStatutorySetting extends BaseEntity {

    @Column(name = "designation_id", nullable = false, updatable = false)
    private UUID designationId;

    @Column(name = "statutory_category_id", nullable = false, updatable = false)
    private UUID statutoryCategoryId;

    @Column(name = "enabled", nullable = false, updatable = false)
    private boolean enabled;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private StatutoryVersionStatus status;

    protected DesignationStatutorySetting() {
        // required by JPA
    }

    public DesignationStatutorySetting(UUID designationId, UUID statutoryCategoryId, boolean enabled,
                                       LocalDate effectiveFrom, String reason) {
        this.designationId = designationId;
        this.statutoryCategoryId = statutoryCategoryId;
        this.enabled = enabled;
        this.effectiveFrom = effectiveFrom;
        this.reason = reason;
        this.status = StatutoryVersionStatus.ACTIVE;
    }

    public boolean isLive() {
        return status == StatutoryVersionStatus.ACTIVE;
    }

    public void cancel() {
        this.status = StatutoryVersionStatus.CANCELLED;
    }
}
