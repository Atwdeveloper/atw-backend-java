package in.anytimework.atwbackend.masterdata.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The statutory minimum daily wage for a (state, skill category) pair, effective from a given date.
 * Deliberately immutable once created: {@code minDailyRate}/{@code effectiveFrom}/{@code stateId}/
 * {@code skillCategoryId} have no setters, by design - a rate change is a NEW row with its own
 * {@code effectiveFrom}, never an edit of an existing one. Government minimum-wage notifications are
 * themselves always date-effective, and a flat, overwrite-in-place table (legacy's actual design)
 * loses the history needed to recompute a past payroll period correctly. The only mutation allowed
 * is {@link #activate()}/{@link #deactivate()}; which status changes are allowed is decided by
 * {@code MinimumWageRateService} (payroll redesign step 2d, AS-34: only a rate that hasn't started can be
 * switched off, and a rate switched off stays off).
 *
 * <p>Since step 2d (AS-34, V87) a new rate starts tomorrow or later ({@link #scheduled}); a date that has
 * already started is saved only as a late government notice ({@link #lateNotice}: Super Admin, with a reason),
 * which may replace the ACTIVE row of the same date ({@code replacesRateId}). Those three fields are written
 * once, like the rest of the row. The public 4-argument constructor stays for the dev seed and the tests,
 * which insert rates of any date straight through the repository: it makes an ordinary row (not a late
 * notice, no reason).</p>
 *
 * <p>{@code stateId}/{@code skillCategoryId} are plain UUIDs into this same module's other tables,
 * not JPA relationships - consistent with {@link Skill#getDesignationId()} and the rest of this
 * module's simple-parent-pointer convention.</p>
 */
@Getter
@Entity
@Table(name = "minimum_wage_rate")
public class MinimumWageRate extends BaseEntity {

    @Column(name = "state_id", nullable = false)
    private UUID stateId;

    @Column(name = "skill_category_id", nullable = false)
    private UUID skillCategoryId;

    @Column(name = "min_daily_rate", nullable = false, precision = 10, scale = 2)
    private BigDecimal minDailyRate;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    /**
     * A late government notice: a rate for a date that had already started when it was saved (Super Admin,
     * reason required). Credits already made from that date keep the old minimum wage; staff settle them by hand.
     */
    @Column(name = "late_notice", nullable = false, updatable = false)
    private boolean lateNotice;

    /** Why the rate was saved, e.g. the government notification's number and date; required on a late notice. */
    @Column(name = "reason", updatable = false, length = 500)
    private String reason;

    /** The ACTIVE row of the same state, skill category and date that this late notice replaced (switched off). */
    @Column(name = "replaces_rate_id", updatable = false)
    private UUID replacesRateId;

    protected MinimumWageRate() {
        // required by JPA
    }

    /** An ordinary rate (not a late notice, no reason). The dev seed and the tests save rows of any date with it. */
    public MinimumWageRate(UUID stateId, UUID skillCategoryId, BigDecimal minDailyRate, LocalDate effectiveFrom) {
        this(stateId, skillCategoryId, minDailyRate, effectiveFrom, false, null, null);
    }

    private MinimumWageRate(UUID stateId, UUID skillCategoryId, BigDecimal minDailyRate, LocalDate effectiveFrom,
                            boolean lateNotice, String reason, UUID replacesRateId) {
        this.stateId = stateId;
        this.skillCategoryId = skillCategoryId;
        this.minDailyRate = minDailyRate;
        this.effectiveFrom = effectiveFrom;
        this.status = ActiveStatus.ACTIVE;
        this.lateNotice = lateNotice;
        this.reason = reason;
        this.replacesRateId = replacesRateId;
    }

    /**
     * A rate saved ahead of its date (from tomorrow or later; the service checks the date).
     *
     * @param reason why it was saved, or {@code null}
     */
    public static MinimumWageRate scheduled(UUID stateId, UUID skillCategoryId, BigDecimal minDailyRate,
                                            LocalDate effectiveFrom, String reason) {
        return new MinimumWageRate(stateId, skillCategoryId, minDailyRate, effectiveFrom, false, reason, null);
    }

    /**
     * A late government notice: a rate for a date that has already started (today or earlier; the service checks
     * the date and that the caller is a Super Admin).
     *
     * @param reason         why it is saved late, e.g. the government notification's number and date; required
     * @param replacesRateId the ACTIVE row of the same date it replaces (the caller switches that row off first), or
     *                       {@code null} when the date had no rate
     */
    public static MinimumWageRate lateNotice(UUID stateId, UUID skillCategoryId, BigDecimal minDailyRate,
                                             LocalDate effectiveFrom, String reason, UUID replacesRateId) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A late government notice needs a reason.");
        }
        return new MinimumWageRate(stateId, skillCategoryId, minDailyRate, effectiveFrom, true, reason, replacesRateId);
    }

    public void activate() {
        this.status = ActiveStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = ActiveStatus.INACTIVE;
    }
}
