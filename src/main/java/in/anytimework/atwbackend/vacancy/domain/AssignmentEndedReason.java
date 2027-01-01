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
 * that method necessarily references this enum too. Same precedent as {@code payroll.settings.domain.PayrollSettingKey}/
 * {@code vacancy.domain.VacancyType}'s identical annotation - see those enums' own Javadoc for the full
 * reasoning. Without this, {@code ApplicationModules.verify()} fails.
 *
 * <p><strong>Every reason has a real caller</strong>: {@link #COMPANY_REMOVAL} ({@code VacancyApplicationService#removeWorker}),
 * {@link #EXTENSION_CONFLICT} ({@code VacancyService#update}'s end-date-extension overlap check),
 * {@link #AUTO_EXIT_ABSENCE} and {@link #DAY1_NO_SHOW} (the attendance module's close-out, and a rejected manual
 * entry for the auto-exit; both through {@code VacancyAssignmentLookupServiceImpl#endAssignment}),
 * {@link #VACANCY_CANCELLED} ({@code VacancyCancellationService}, a cancel before the first day) and
 * {@link #VACANCY_ENDED} / {@link #VACANCY_CANCELLED} ({@code VacancyExpiryServiceImpl}, the nightly expiry, plan §18
 * BC-5); the last two go through {@code VacancyApplication#recordVacancyEnd}:
 * <ul>
 *   <li>{@link #AUTO_EXIT_ABSENCE} - the attendance module's 3-consecutive-unannounced-absence rule
 *       ({@code PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS}).</li>
 *   <li>{@link #DAY1_NO_SHOW} - a worker's very first scheduled day with no show at all (an immediate
 *       exit per the governing spec, not subject to the 3-day rule above).</li>
 *   <li>{@link #VACANCY_ENDED} - the vacancy itself ran to its {@code endDate}: the nightly expiry ends every
 *       booking still active once the last shift's check-out has closed and payroll has settled every booking, and
 *       marks the vacancy EXPIRED.</li>
 *   <li>{@link #VACANCY_CANCELLED} - the vacancy itself was cancelled (step 2h): at once for a cancel before the
 *       first day, or by the nightly expiry once a kept (started) day is over.</li>
 *   <li>{@link #EXTENSION_CONFLICT} - <strong>new this phase</strong>: a worker's vacancy was extended,
 *       but this SAME worker already has another currently-active assignment elsewhere whose own dates
 *       would overlap the newly-extended period - per the governing spec ("a worker whose extended days
 *       overlap another booking keeps his old end date"), this worker's own assignment is ended now
 *       (not deferred to the original end date - this codebase has no mechanism for a future-dated/
 *       scheduled assignment ending; every {@code AssignmentEndedReason} here is recorded at the instant
 *       the ending is decided), so the vacancy's own, now-longer-running slot can start looking for a
 *       replacement with a full runway ahead of it. Deliberately NOT {@link #VACANCY_ENDED} - the vacancy
 *       itself was just extended, not ended; only this one worker's participation stops early.</li>
 * </ul>
 *
 * <p><strong>Every ending publishes {@code VacancyAssignmentEndedEvent}</strong> (plan §18 AO-Q3), which the
 * attendance module uses to flag the worker's open day as a forgotten check-out:
 * {@code VacancyApplicationService#removeWorker} publishes it for {@link #COMPANY_REMOVAL},
 * {@code VacancyAssignmentLookupServiceImpl#endAssignment} for the attendance reasons and the extension conflict, and
 * {@code VacancyCancellationService} and {@code VacancyExpiryServiceImpl} for the ones they write. A new ending must
 * publish it too, never set {@code assignment_ended_at} on its own: an ending that skips the event leaves the
 * worker's open day open and its Salary pay unreleased at the exit.</p>
 */
@NamedInterface("api")
public enum AssignmentEndedReason {
    AUTO_EXIT_ABSENCE,
    DAY1_NO_SHOW,
    COMPANY_REMOVAL,
    VACANCY_ENDED,
    VACANCY_CANCELLED,
    EXTENSION_CONFLICT
}
