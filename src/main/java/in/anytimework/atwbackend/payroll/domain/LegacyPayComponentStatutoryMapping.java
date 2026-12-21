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
 * Whether a {@link LegacyPayComponent} counts toward a given {@link StatutoryHead}'s base, effective from a
 * given date: the OLD design's way of storing the spec's "rate minus bonus minus EL" minimum-wage base. Same
 * dated, append-only shape as the old {@code payroll_rate} table (dropped in V70): a correction was always a new row, never an edit.
 *
 * <p>Read-only since payroll redesign step 1b: V69 renamed the table to
 * {@code legacy_pay_component_statutory_mapping} and step 1b deleted its admin API. Renamed from
 * {@code PayComponentStatutoryMapping} together with {@link LegacyPayComponent}. Step 1f deletes it with the
 * old engine; the redesign replaces it with the statutory ticks of a Pay Structure version.</p>
 *
 * <p>{@code payComponentId} is a plain UUID column with a DB foreign key into {@code legacy_pay_component.id},
 * deliberately NOT a JPA {@code @ManyToOne} - this project never uses JPA relationships for this kind of
 * reference lookup; mirrors how {@code MinimumWageRate} references {@code stateId}/{@code skillCategoryId}.</p>
 *
 * <p>{@code excluded = true} means this component does NOT count toward the named statutory head's base
 * (e.g. {@code BONUS}/{@code EL} are excluded from the minimum-wage comparison).</p>
 */
@Getter
@Entity
@Table(name = "legacy_pay_component_statutory_mapping")
public class LegacyPayComponentStatutoryMapping extends BaseEntity {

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

    protected LegacyPayComponentStatutoryMapping() {
        // required by JPA
    }

    /** Kept for the lookup's unit test, which builds rows in memory; production code never creates one. */
    public LegacyPayComponentStatutoryMapping(UUID payComponentId, StatutoryHead statutoryHead, boolean excluded,
                                              LocalDate effectiveFrom) {
        this.payComponentId = payComponentId;
        this.statutoryHead = statutoryHead;
        this.excluded = excluded;
        this.effectiveFrom = effectiveFrom;
        this.status = ActiveStatus.ACTIVE;
    }
}
