package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * The exit marker of one Salary assignment whose worker has left (plan §18 AJ-21, AR-10, AR-11): which of its days the
 * exit releases. Its Salary credits for those days are released at the exit (kind {@link ReleaseKind#EXIT}) instead of
 * waiting for their month's release, and a credit made later for such a day starts released.
 *
 * <ul>
 *   <li>{@link ExitKind#ENDED} - the assignment ended: every day ({@code releasedThrough} is empty).</li>
 *   <li>{@link ExitKind#VACANCY_END_DATE} - the vacancy's end date passed: the days up to {@code releasedThrough}.</li>
 * </ul>
 *
 * <p>One per assignment (a unique key). It only ever widens: a later end date, or ENDED; never narrower, so a day once
 * released stays released. Read and written only under payroll's per-assignment advisory lock
 * ({@link PayrollCreditRepository#lockAssignment}), which every credit write of the assignment takes first: so a credit
 * either sees the marker and starts released, or is written before it and released by the exit's own UPDATE.</p>
 */
@Getter
@Entity
@Table(name = "payroll_exit_release")
public class PayrollExitRelease extends BaseEntity {

    @Column(name = "vacancy_application_id", nullable = false, updatable = false)
    private UUID vacancyApplicationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "exit_kind", nullable = false, length = 20)
    private ExitKind exitKind;

    /** The last day the exit releases (a VACANCY_END_DATE marker); empty for ENDED (every day). */
    @Column(name = "released_through")
    private LocalDate releasedThrough;

    protected PayrollExitRelease() {
        // required by JPA
    }

    private PayrollExitRelease(UUID vacancyApplicationId, LocalDate releasedThrough) {
        this.vacancyApplicationId = Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        this.exitKind = releasedThrough == null ? ExitKind.ENDED : ExitKind.VACANCY_END_DATE;
        this.releasedThrough = releasedThrough;
    }

    /**
     * A new marker.
     *
     * @param releasedThrough the vacancy end date that passed (a VACANCY_END_DATE marker), or {@code null} when the
     *                        assignment ended (ENDED: every day)
     */
    public static PayrollExitRelease of(UUID vacancyApplicationId, LocalDate releasedThrough) {
        return new PayrollExitRelease(vacancyApplicationId, releasedThrough);
    }

    /**
     * Whether this marker already releases everything an exit asking for {@code requested} would: then that exit has
     * nothing to do. ENDED covers every request; a request for every day ({@code null}) needs ENDED; a date is covered
     * up to {@code releasedThrough}.
     *
     * @param requested the day an exit releases through, or {@code null} for every day (the assignment ended)
     */
    public boolean covers(LocalDate requested) {
        if (exitKind == ExitKind.ENDED) {
            return true;
        }
        return requested != null && !requested.isAfter(releasedThrough);
    }

    /** Whether the exit releases the credit of this day (a credit for it starts released, or is released). */
    public boolean coversDay(LocalDate creditDate) {
        Objects.requireNonNull(creditDate, "creditDate");
        return exitKind == ExitKind.ENDED || !creditDate.isAfter(releasedThrough);
    }

    /**
     * Widens the marker to also release what an exit asking for {@code requested} releases: {@code null} (the
     * assignment ended) makes it ENDED; a later date moves {@code releasedThrough} on. It never narrows: an earlier or
     * equal date changes nothing, and ENDED stays ENDED.
     *
     * @param requested the day an exit releases through, or {@code null} for every day
     */
    public void widenTo(LocalDate requested) {
        if (exitKind == ExitKind.ENDED) {
            return;
        }
        if (requested == null) {
            this.exitKind = ExitKind.ENDED;
            this.releasedThrough = null;
        } else if (requested.isAfter(releasedThrough)) {
            this.releasedThrough = requested;
        }
    }
}
