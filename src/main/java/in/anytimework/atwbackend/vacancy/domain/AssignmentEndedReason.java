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
 * <p><strong>{@link #COMPANY_REMOVAL}, and - from this phase - {@link #EXTENSION_CONFLICT}, now have real
 * callers</strong> ({@code VacancyApplicationService#removeWorker} and {@code VacancyService#update}'s
 * end-date-extension overlap check, respectively; {@code VacancyAssignmentLookupServiceImpl#endAssignment}
 * is the single entry point both the attendance module AND {@code VacancyService} itself call through).
 * The remaining three are defined now, as the governing spec's own terminology for endings a LATER phase
 * will implement, so that later work needs no further schema change to adopt them - same "define the name
 * now, wire the caller later" precedent as {@link ApplicationSource}:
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
