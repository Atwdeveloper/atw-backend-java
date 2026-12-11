package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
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
 * Whether a {@link PayComponent} counts toward a given {@link StatutoryHead}'s base, effective from a
 * given date - reproduces, as admin-editable data instead of hardcoded logic, a fixed formula from the
 * governing spec: minimum-wage-relevant pay is "rate minus bonus minus EL". Same versioned/
 * effective-dated/append-only shape as {@link PayrollRate} - {@code payComponentId}/{@code statutoryHead}/
 * {@code excluded}/{@code effectiveFrom} have no setters; a correction is always a new row, never an edit.
 * The only mutation allowed is {@link #activate()}/{@link #deactivate()}.
 *
 * <p>{@code payComponentId} is a plain UUID column with a DB foreign key into {@code pay_component.id},
 * deliberately NOT a JPA {@code @ManyToOne} - this project never uses cross-aggregate JPA relationships
 * for this kind of reference lookup, even within the same module; mirrors exactly how
 * {@code MinimumWageRate} references {@code stateId}/{@code skillCategoryId} as plain UUIDs rather than
 * entity associations (see that class's own Javadoc).</p>
 *
 * <p>{@code excluded = true} means this component does NOT count toward the named statutory head's base
 * (e.g. {@code BONUS}/{@code EL} are excluded from the minimum-wage comparison; {@code NIGHT_ALLOWANCE} is
 * not).</p>
 */
@Getter
@Entity
@Table(name = "pay_component_statutory_mapping")
public class PayComponentStatutoryMapping extends BaseEntity {

    @Column(name = "pay_component_id", nullable = false)
    private UUID payComponentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "statutory_head", nullable = false, length = 30)
    private StatutoryHead statutoryHead;

    @Column(name = "excluded", nullable = false)
    private boolean excluded;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected PayComponentStatutoryMapping() {
        // required by JPA
    }

    public PayComponentStatutoryMapping(UUID payComponentId, StatutoryHead statutoryHead, boolean excluded, LocalDate effectiveFrom) {
        this.payComponentId = payComponentId;
        this.statutoryHead = statutoryHead;
        this.excluded = excluded;
        this.effectiveFrom = effectiveFrom;
        this.status = ActiveStatus.ACTIVE;
    }

    public void activate() {
        this.status = ActiveStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = ActiveStatus.INACTIVE;
    }
}
