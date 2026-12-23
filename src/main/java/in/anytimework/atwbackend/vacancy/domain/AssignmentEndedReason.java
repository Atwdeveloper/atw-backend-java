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
 * <p><strong>Four reasons have real callers</strong>: {@link #COMPANY_REMOVAL} ({@code VacancyApplicationService#removeWorker}),
 * {@link #EXTENSION_CONFLICT} ({@code VacancyService#update}'s end-date-extension overlap check), and
 * {@link #AUTO_EXIT_ABSENCE} and {@link #DAY1_NO_SHOW} (the attendance module's close-out, and a rejected manual
 * entry for the auto-exit); every one but {@code removeWorker} goes through
 * {@code VacancyAssignmentLookupServiceImpl#endAssignment}. {@link #VACANCY_ENDED} and {@link #VACANCY_CANCELLED}
 * are defined now, as the governing spec's own terminology for endings later work will wire, so that it needs no
 * further schema change to adopt them - same "define the name now, wire the caller later" precedent as
 * {@link ApplicationSource}:
 * <ul>
 *   <li>{@link #AUTO_EXIT_ABSENCE} - the attendance module's 3-consecutive-unannounced-absence rule
 *       ({@code PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS}).</li>
 *   <li>{@link #DAY1_NO_SHOW} - a worker's very first scheduled day with no show at all (an immediate
 *       exit per the governing spec, not subject to the 3-day rule above).</li>
 *   <li>{@link #VACANCY_ENDED} - the vacancy itself reached its {@code endDate} (still not wired this
 *       round either - a future scheduled sweep's job, not {@code VacancyService#update}'s: that method
 *       only ever EXTENDS {@code endDate}, it never reaches it).</li>
 *   <li>{@link #VACANCY_CANCELLED} - the vacancy itself was cancelled (the not-yet-built cancel / shorten
 *       flow - see {@code docs/payroll-redesign-plan.md} §4.7, Cancellation Compensation, Phase 2).</li>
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
 * {@code VacancyApplicationService#removeWorker} publishes it for {@link #COMPANY_REMOVAL}, and
 * {@code VacancyAssignmentLookupServiceImpl#endAssignment} for every other reason. So the future
 * {@link #VACANCY_ENDED}/{@link #VACANCY_CANCELLED} endings must go through {@code endAssignment}, never set
 * {@code assignment_ended_at} on their own: an ending that skips the event leaves the worker's open day open.</p>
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
