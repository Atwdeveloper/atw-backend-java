package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.modulith.NamedInterface;

/**
 * Why a {@link VacancyApplication}'s {@code ACCEPTED} assignment stopped being active (see that class's
 * own Javadoc for why this is independent of {@code status}, which never changes away from
 * {@code ACCEPTED} once reached).
 *
 * <p>Explicitly annotated {@code @NamedInterface("api")} even though it lives in {@code vacancy.domain}
 * (not the {@code vacancy.application.lookup} named-interface package) - {@code
 * VacancyAssignmentEndingService#endAssignment} (the attendance module's entry point for its
 * 3-consecutive-absence auto-exit and day-1-no-show rules) takes this type, so any other module calling
 * that method necessarily references this enum too. Same precedent as {@code payroll.domain.PayrollRateType}/
 * {@code vacancy.domain.VacancyType}'s identical annotation - see those enums' own Javadoc for the full
 * reasoning. Without this, {@code ApplicationModules.verify()} fails.
 *
 * <p><strong>Only {@link #COMPANY_REMOVAL} has a real caller this round</strong>
 * ({@code VacancyApplicationService#removeWorker}). The other four are defined now, as the governing
 * spec's own terminology for endings a LATER phase will implement, so that later work needs no further
 * schema change to adopt them - same "define the name now, wire the caller later" precedent as
 * {@link ApplicationSource}/{@link VacancyCancellationEventType}:
 * <ul>
 *   <li>{@link #AUTO_EXIT_ABSENCE} - the (not-yet-built) attendance module's 3-consecutive-unannounced-
 *       absence rule ({@code PayrollRateType.AUTO_EXIT_ABSENCE_DAYS}).</li>
 *   <li>{@link #DAY1_NO_SHOW} - a worker's very first scheduled day with no show at all (an immediate
 *       exit per the governing spec, not subject to the 3-day rule above).</li>
 *   <li>{@link #VACANCY_ENDED} - the vacancy itself reached its {@code endDate}.</li>
 *   <li>{@link #VACANCY_CANCELLED} - the vacancy itself was cancelled (this module's own not-yet-built
 *       Phase 2 cancellation flow - see {@code VacancyCancellation}).</li>
 * </ul>
 */
@NamedInterface("api")
public enum AssignmentEndedReason {
    AUTO_EXIT_ABSENCE,
    DAY1_NO_SHOW,
    COMPANY_REMOVAL,
    VACANCY_ENDED,
    VACANCY_CANCELLED
}
