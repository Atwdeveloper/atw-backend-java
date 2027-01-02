package in.anytimework.atwbackend.attendance.leave.application;

import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplication;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationRepository;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationStatus;
import in.anytimework.atwbackend.attendance.leave.domain.WorkerElBalance;
import in.anytimework.atwbackend.attendance.leave.domain.WorkerElBalanceRepository;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.application.EmployedDays;
import in.anytimework.atwbackend.attendance.application.FestivalCalendar;
import in.anytimework.atwbackend.attendance.application.SalaryMonthChangedEvent;

/**
 * Leave applications (apply/decide/the "no response within the window" silent-approval resolver) and the
 * EL-consumption side effect an approval (explicit or silent) triggers for a SALARY-type vacancy worker
 * (only for a working day not worked, with a whole EL day left - see {@link #applyElIfEligible}; for a past day it also
 * has the month's month-end adjustment checked again, step 2b).
 * Authorization ({@code leave_application.apply}/{@code .approve}/{@code .view})
 * is left entirely to the admin controller - this codebase's standing "service layer has zero permission
 * checks" convention.
 *
 * <p><strong>No worker/company-portal self-apply flow exists yet</strong> (confirmed project decision -
 * see this codebase's vacancy-module precedent for the identical situation with direct-assign): {@link
 * #apply} is called by an ADMIN recording a leave application on a worker's behalf, not by the worker
 * themselves. The acting admin is already captured automatically via {@code BaseEntity}'s standard {@code
 * createdBy} JPA auditing (see {@code shared.persistence.SecurityAuditorAware}) - {@link #apply}
 * deliberately takes no separate {@code appliedByAdminId} parameter for this reason (a parameter nothing
 * would ever read is worse than no parameter at all); see this task's own final report for this exact
 * deviation from the literally-requested signature.</p>
 *
 * <p><strong>{@link #hasApprovedOrPendingLeave} is also this module's {@link LeaveLookup} implementation
 * bean</strong> - the online-punch/daily-fact engine's {@code AttendanceService.closeOutMissedDays} depends
 * on exactly this method (via that seam interface) to tell an excused absence (an applied, non-rejected
 * leave covers the day) apart from an unexcused one that counts toward auto-exit/day-1-no-show. The two
 * were originally built by separate concurrent agents against a shared interface contract with a temporary
 * always-false placeholder bean on the other side ({@code NoLeaveApplicationYetLeaveLookup}, now removed -
 * leaving it in place alongside this class implementing the same interface would have given Spring two
 * ambiguous candidate beans for {@code LeaveLookup}).</p>
 */
@Service
public class LeaveApplicationService implements LeaveLookup {

    private static final Logger log = LoggerFactory.getLogger(LeaveApplicationService.class);

    /** One EL day per leave day - the governing spec never describes a leave application spanning more than one calendar day. */
    private static final BigDecimal ONE_DAY = BigDecimal.ONE;

    private final LeaveApplicationRepository leaveApplications;
    private final WorkerElBalanceRepository elBalances;
    private final AttendanceRepository attendances;
    private final VacancyAssignmentLookupService vacancyApplicationLookup;
    private final WorkerLookupService workerLookup;
    private final AdminActorLookupService adminActorLookup;
    /** Announces an EL draw for a past day ({@link SalaryMonthChangedEvent}, step 2b) in the deciding transaction. */
    private final ApplicationEventPublisher events;
    /** The company festivals (step 2f): a festival pays the day, so it never draws Earned Leave (AY-5, AY-6). */
    private final FestivalCalendar festivalCalendar;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    public LeaveApplicationService(LeaveApplicationRepository leaveApplications, WorkerElBalanceRepository elBalances,
                                   AttendanceRepository attendances,
                                   VacancyAssignmentLookupService vacancyApplicationLookup, WorkerLookupService workerLookup,
                                   AdminActorLookupService adminActorLookup, ApplicationEventPublisher events,
                                   FestivalCalendar festivalCalendar, Clock clock,
                                   PlatformTransactionManager transactionManager) {
        this.leaveApplications = leaveApplications;
        this.elBalances = elBalances;
        this.attendances = attendances;
        this.vacancyApplicationLookup = vacancyApplicationLookup;
        this.workerLookup = workerLookup;
        this.adminActorLookup = adminActorLookup;
        this.events = events;
        this.festivalCalendar = festivalCalendar;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Applies for leave on {@code vacancyApplicationId}'s behalf for {@code leaveDate} - MUST be strictly
     * in the future relative to today (rejected otherwise; "applied before the shift it concerns"). Rejects
     * a duplicate application for the same (assignment, date) pair REGARDLESS of that existing row's own
     * status (even a REJECTED one) - {@code uq_leave_application_vacancy_application_date} is a plain,
     * non-partial UNIQUE constraint per this module's own migration, so at most one application EVER exists
     * for a given (assignment, date); this is the literal schema this task specified, not a refinement of
     * my own invention. No cap on how many leave applications a worker may submit (across different dates).
     */
    @Transactional
    public LeaveApplicationView apply(UUID vacancyApplicationId, LocalDate leaveDate) {
        if (leaveDate == null) {
            throw new ValidationException("leaveDate is required.");
        }
        if (!leaveDate.isAfter(LocalDate.now(clock))) {
            throw new ValidationException("leaveDate must be in the future (leave must be applied before the shift it concerns).");
        }
        if (!vacancyApplicationLookup.exists(vacancyApplicationId)) {
            throw new ResourceNotFoundException("Vacancy application not found");
        }
        if (leaveApplications.findByVacancyApplicationIdAndLeaveDate(vacancyApplicationId, leaveDate).isPresent()) {
            throw new BusinessRuleException("A leave application already exists for this assignment and date.");
        }
        LeaveApplication application = leaveApplications.save(new LeaveApplication(vacancyApplicationId, leaveDate, clock.instant()));
        return toView(application);
    }

    /**
     * An explicit company decision - {@code approved = true} also triggers {@link #applyElIfEligible}
     * (SALARY-type vacancy, a working day not worked, a whole EL day left: consumes 1 EL day and marks this
     * application {@code elApplied}; otherwise unpaid, but still non-auto-exit-counting since it was applied, not
     * unannounced).
     * Rejected if the application is not currently {@code PENDING} (already decided, or already
     * silently-approved - the nightly {@link #resolveSilentApprovals} got there first).
     */
    @Transactional
    public LeaveApplicationView decide(UUID leaveApplicationId, boolean approved, UUID decidedByAdminId) {
        LeaveApplication application = leaveApplications.findByIdForUpdate(leaveApplicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Leave application not found"));
        if (application.getStatus() != LeaveApplicationStatus.PENDING) {
            throw new BusinessRuleException("This leave application has already been resolved (current status: "
                    + application.getStatus() + ").");
        }
        if (approved) {
            application.approve(decidedByAdminId, clock.instant());
            applyElIfEligible(application);
        } else {
            application.reject(decidedByAdminId, clock.instant());
        }
        application = leaveApplications.save(application);
        return toView(application);
    }

    /**
     * The spec's "no response = approved leave" (§7.6): every application still {@code PENDING} whose leave day is on
     * or before {@code through} becomes {@code SILENTLY_APPROVED}, with the same EL draw-down an explicit approval makes
     * ({@link #applyElIfEligible}). Run by the nightly job for the days that have passed ({@code through} = yesterday,
     * payroll redesign step 1h-4), so a company can still answer during the leave day itself ({@link #decide} has no
     * date check). Nothing in pay waits for it: the close-out treats a pending leave like an approved one
     * ({@code AttendanceService#absenceStatus}).
     *
     * <p>Each application in its own transaction ({@code REQUIRES_NEW}), locked and re-checked first: one an admin
     * decided after the list was read is skipped, never decided twice, and one that fails is logged while the others
     * still go through. Deliberately not {@code @Transactional} itself.</p>
     *
     * @return how many applications were silently approved
     */
    public int resolveSilentApprovals(LocalDate through) {
        Objects.requireNonNull(through, "through");
        int resolvedCount = 0;
        for (UUID id : leaveApplications.findPendingIdsDatedOnOrBefore(through)) {
            try {
                if (Boolean.TRUE.equals(requiresNewTransaction.execute(status -> resolveSilentApproval(id)))) {
                    resolvedCount++;
                }
            } catch (RuntimeException e) {
                log.error("Leave silent approval failed for application {}", id, e);
            }
        }
        if (resolvedCount > 0) {
            log.info("Leave silent approval resolved {} application(s) dated on or before {}", resolvedCount, through);
        }
        return resolvedCount;
    }

    /** One application, locked: silently approved when still pending (true), else left as it is (false). */
    private boolean resolveSilentApproval(UUID leaveApplicationId) {
        LeaveApplication locked = leaveApplications.findByIdForUpdate(leaveApplicationId).orElse(null);
        if (locked == null || locked.getStatus() != LeaveApplicationStatus.PENDING) {
            return false; // decided after the list was read (e.g. an admin's decide() won the race)
        }
        locked.markSilentlyApproved();
        applyElIfEligible(locked);
        leaveApplications.save(locked);
        return true;
    }

    /**
     * True if {@code vacancyApplicationId} has a leave application covering {@code date} that is NOT (yet,
     * or ever) {@code REJECTED} - i.e. this day is "leave, not absence", regardless of pay. Implements
     * {@link LeaveLookup} - see this class's own Javadoc.
     */
    @Override
    @Transactional(readOnly = true)
    public boolean hasApprovedOrPendingLeave(UUID vacancyApplicationId, LocalDate date) {
        return leaveApplications.existsByVacancyApplicationIdAndLeaveDateAndStatusNot(
                vacancyApplicationId, date, LeaveApplicationStatus.REJECTED);
    }

    /** True only once {@code date}'s leave application (if any) was confirmed EL-covered (paid) - see {@link LeaveApplication#isElApplied()}. False (never throws) if no application exists for that date at all. */
    @Transactional(readOnly = true)
    public boolean isElCovered(UUID vacancyApplicationId, LocalDate date) {
        return leaveApplications.findByVacancyApplicationIdAndLeaveDate(vacancyApplicationId, date)
                .map(LeaveApplication::isElApplied)
                .orElse(false);
    }

    /**
     * Every leave application ever recorded against one assignment, in no set order unless the caller's
     * {@link Pageable} sorts it (sort and paging come from the caller; no sort list is checked here).
     */
    @Transactional(readOnly = true)
    public PageResponse<LeaveApplicationView> list(UUID vacancyApplicationId, Pageable pageable) {
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(vacancyApplicationId);
        WorkerSummary worker = resolveWorkerOrNull(summary.workerId());
        Page<LeaveApplication> page = leaveApplications.findByVacancyApplicationId(vacancyApplicationId, pageable);
        Set<UUID> deciderIds = page.getContent().stream().map(LeaveApplication::getDecidedByAdminId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, String> adminNames = adminActorLookup.findNames(deciderIds);
        return PageResponse.from(page.map(a -> toView(a, summary, worker, adminNames)));
    }

    /**
     * Draws down 1 EL day if, and only if, this is a {@link VacancyType#SALARY} vacancy, the leave date is one of the
     * assignment's working days (a day it employs the worker on, {@link EmployedDays}, that is not a week-off), the
     * worker didn't work that day after all, and at least one whole EL day remains at this company - otherwise a no-op (unpaid, but the application itself still counts as
     * "applied", never as an unannounced absence, regardless of this method's outcome). Shared by both
     * {@link #decide}'s approval path and {@link #resolveSilentApprovals} - the EL-eligibility rule applies identically
     * to an explicit and a silent approval.
     *
     * <p>The spec fills an applied leave day from EL (§7.6); it says nothing of a date that is no working day (after
     * the assignment ended, an application never accepted, a week-off - Salary already pays a week-off as a day off),
     * of a day the worker came to work anyway, or of a balance under one day. Step 1h-4's review: the nightly job now approves such applications after their date, so none of
     * these draws EL - there is no absent working day to fill, and a part-day balance can't fill a whole day. Awaiting
     * the owner's confirmation (plan §18 AQ). A day worked after an approval made in advance keeps the EL drawn.</p>
     *
     * <p>An EL draw for a day before today (a decision or a silent approval made after the leave day) also publishes
     * {@link SalaryMonthChangedEvent} ({@code EL_DRAW}) for the leave day's month, in the deciding transaction (payroll
     * redesign step 2b, R7c): the day turns from an unpaid absence into paid leave, and the walk may already have
     * checked the month's month-end adjustment, so it is checked again after the commit. A draw made in advance
     * publishes nothing: the walk reads the EL flag when it checks the month.</p>
     */
    private void applyElIfEligible(LeaveApplication application) {
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(application.getVacancyApplicationId());
        if (summary.vacancyType() != VacancyType.SALARY) {
            return; // DAILY/HOURLY/PIECE_RATE vacancies have no EL concept at all - per the governing spec
        }
        LocalDate leaveDate = application.getLeaveDate();
        if (EmployedDays.notEmployedReason(summary, leaveDate, clock.getZone()).isPresent()) {
            log.info("Leave application {}: no Earned Leave drawn, {} is not one of the assignment's working days",
                    application.getId(), leaveDate);
            return;
        }
        if (summary.weekOffDays().contains(leaveDate.getDayOfWeek())) {
            log.info("Leave application {}: no Earned Leave drawn, {} is a week-off (paid as a day off anyway)",
                    application.getId(), leaveDate);
            return;
        }
        if (festivalCalendar.on(summary, leaveDate).isPresent()) {
            application.withholdElForFestival(); // drawn if the day stops being a festival (AY-6)
            log.info("Leave application {}: no Earned Leave drawn, {} is a festival (paid as a day off anyway)",
                    application.getId(), leaveDate);
            return;
        }
        if (workedOn(summary.vacancyApplicationId(), leaveDate)) {
            log.info("Leave application {}: no Earned Leave drawn, the worker worked on {}", application.getId(),
                    leaveDate);
            return;
        }
        WorkerElBalance balance = elBalances.findByWorkerIdAndCompanyIdForUpdate(summary.workerId(), summary.companyId()).orElse(null);
        if (balance == null || balance.availableDays().compareTo(ONE_DAY) < 0) {
            return; // no balance on file, or less than one whole day left - unpaid, but still excused (already applied)
        }
        balance.consume(ONE_DAY);
        elBalances.save(balance);
        application.markElApplied();
        if (leaveDate.isBefore(LocalDate.now(clock))) {
            // R7c: the month's adjustment may already count this day as an unpaid absence; check it after the commit.
            events.publishEvent(SalaryMonthChangedEvent.of(summary.vacancyApplicationId(), YearMonth.from(leaveDate),
                    MonthEndAdjustmentTrigger.EL_DRAW));
        }
    }

    /**
     * Checks the approved leave on {@code dates} again after the company's festival calendar changed (payroll redesign
     * step 2f, plan §18 AY-6), each application locked: a Salary leave day that is now a festival gives back the Earned
     * Leave it drew (the festival pays the day) and is marked held back by the festival; a day held back that is no
     * longer a festival draws it again when the balance allows, else it stays unpaid (excused) leave, and the mark is
     * cleared either way. Only a day a festival held back draws again: a leave left unpaid at approval for want of
     * balance is never drawn by a festival change (plan §18 AY-26). Pending applications on those dates are locked too,
     * so a decision made while the festival was saved is waited for and checked once it commits. Other companies' leave
     * on those dates is left alone. Safe to run more than once.
     *
     * @return how many applications changed
     */
    @Transactional
    public int recheckEarnedLeaveOnFestivalDates(UUID companyId, Set<LocalDate> dates) {
        Objects.requireNonNull(companyId, "companyId");
        if (dates == null || dates.isEmpty()) {
            return 0;
        }
        int changed = 0;
        for (UUID id : leaveApplications.findIdsOnDatesForFestivalCheck(dates)) {
            LeaveApplication application = leaveApplications.findByIdForUpdate(id).orElse(null);
            if (application == null || (application.getStatus() != LeaveApplicationStatus.APPROVED
                    && application.getStatus() != LeaveApplicationStatus.SILENTLY_APPROVED)) {
                continue;
            }
            VacancyAssignmentSummary summary;
            try {
                summary = vacancyApplicationLookup.get(application.getVacancyApplicationId());
            } catch (ResourceNotFoundException e) {
                continue;
            }
            if (!companyId.equals(summary.companyId()) || summary.vacancyType() != VacancyType.SALARY) {
                continue;
            }
            boolean festival = festivalCalendar.on(summary, application.getLeaveDate()).isPresent();
            if (festival && application.isElApplied()) {
                giveBackEarnedLeave(application, summary);
                changed++;
            } else if (!festival && application.isElWithheldForFestival()) {
                application.clearElWithheldForFestival();
                applyElIfEligible(application);
                leaveApplications.save(application);
                changed++;
            }
        }
        return changed;
    }

    /**
     * Gives back the Earned Leave drawn in advance for leave days a company removed from the vacancy (payroll redesign
     * step 2h, plan §18 BB-7): each approved leave day of the assignment from {@code from} to {@code to} that drew EL
     * returns it to the balance, each application locked, and is marked so an extension that brings the day back draws
     * it again ({@link #redrawEarnedLeaveForRestoredDays}). The application stays approved. Safe to run more than once.
     *
     * @return how many leave days gave their Earned Leave back
     */
    @Transactional
    public int giveBackEarnedLeaveForRemovedDays(UUID vacancyApplicationId, LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            return 0;
        }
        int given = 0;
        for (LeaveApplication found : leaveApplications.findByVacancyApplicationIdAndLeaveDateBetweenAndElAppliedTrue(
                vacancyApplicationId, from, to)) {
            LeaveApplication application = leaveApplications.findByIdForUpdate(found.getId()).orElse(null);
            if (application == null || !application.isElApplied()) {
                continue;
            }
            VacancyAssignmentSummary summary = vacancyApplicationLookup.get(vacancyApplicationId);
            elBalances.findByWorkerIdAndCompanyIdForUpdate(summary.workerId(), summary.companyId()).ifPresent(balance -> {
                balance.giveBack(ONE_DAY);
                elBalances.save(balance);
            });
            application.returnElForRemovedDay();
            leaveApplications.save(application);
            given++;
            log.info("Leave application {}: Earned Leave given back, {} was removed from the vacancy",
                    application.getId(), application.getLeaveDate());
            if (application.getLeaveDate().isBefore(LocalDate.now(clock))) {
                events.publishEvent(SalaryMonthChangedEvent.of(vacancyApplicationId,
                        YearMonth.from(application.getLeaveDate()), MonthEndAdjustmentTrigger.EL_DRAW));
            }
        }
        return given;
    }

    /**
     * Draws Earned Leave again for leave days an end-date extension brought back (payroll redesign step 2h, plan §18
     * BB-9): each approved leave day of the assignment from {@code from} to {@code to} whose EL went back for a removed
     * day draws it again when the balance allows ({@link #applyElIfEligible}: not a week-off, festival or worked day),
     * else stays unpaid (excused) leave; the mark is cleared either way. Each application locked; safe to repeat.
     *
     * @return how many leave days were checked again
     */
    @Transactional
    public int redrawEarnedLeaveForRestoredDays(UUID vacancyApplicationId, LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            return 0;
        }
        int checked = 0;
        for (LeaveApplication found : leaveApplications
                .findByVacancyApplicationIdAndLeaveDateBetweenAndElReturnedForRemovedDayTrue(vacancyApplicationId, from, to)) {
            LeaveApplication application = leaveApplications.findByIdForUpdate(found.getId()).orElse(null);
            if (application == null || !application.isElReturnedForRemovedDay()) {
                continue;
            }
            application.clearElReturnedForRemovedDay();
            if (application.getStatus() == LeaveApplicationStatus.APPROVED
                    || application.getStatus() == LeaveApplicationStatus.SILENTLY_APPROVED) {
                applyElIfEligible(application);
            }
            leaveApplications.save(application);
            checked++;
        }
        return checked;
    }

    /** A leave day that became a festival: its Earned Leave goes back to the balance (AY-6). */
    private void giveBackEarnedLeave(LeaveApplication application, VacancyAssignmentSummary summary) {
        elBalances.findByWorkerIdAndCompanyIdForUpdate(summary.workerId(), summary.companyId()).ifPresent(balance -> {
            balance.giveBack(ONE_DAY);
            elBalances.save(balance);
        });
        application.returnElForFestival();
        leaveApplications.save(application);
        LocalDate leaveDate = application.getLeaveDate();
        log.info("Leave application {}: Earned Leave given back, {} is now a festival (paid as a day off)",
                application.getId(), leaveDate);
        if (leaveDate.isBefore(LocalDate.now(clock))) {
            // A festival is entered for tomorrow or later, so only a late run gets here; the month is checked again.
            events.publishEvent(SalaryMonthChangedEvent.of(summary.vacancyApplicationId(), YearMonth.from(leaveDate),
                    MonthEndAdjustmentTrigger.EL_DRAW));
        }
    }

    /** Whether the worker came to work on {@code date} on this assignment (its attendance record says present). */
    private boolean workedOn(UUID vacancyApplicationId, LocalDate date) {
        return attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, date)
                .map(day -> day.getStatus() == AttendanceStatus.PRESENT)
                .orElse(false);
    }

    private LeaveApplicationView toView(LeaveApplication application) {
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(application.getVacancyApplicationId());
        WorkerSummary worker = resolveWorkerOrNull(summary.workerId());
        Map<UUID, String> adminNames = application.getDecidedByAdminId() == null
                ? Map.of() : adminActorLookup.findNames(Set.of(application.getDecidedByAdminId()));
        return toView(application, summary, worker, adminNames);
    }

    private static LeaveApplicationView toView(LeaveApplication application, VacancyAssignmentSummary summary,
                                               WorkerSummary worker, Map<UUID, String> adminNames) {
        ActorRef decidedBy = application.getDecidedByAdminId() == null ? null
                : ActorRefs.fromAdminId(application.getDecidedByAdminId(), adminNames);
        return new LeaveApplicationView(application.getId(), application.getVacancyApplicationId(), summary.workerId(),
                worker != null ? worker.workerCode() : "Unknown worker", worker != null ? worker.fullName() : "Unknown worker",
                application.getLeaveDate(), application.getAppliedAt(), application.getStatus(), decidedBy,
                application.getDecidedAt(), application.isElApplied());
    }

    /**
     * Deliberately NOT {@code workerLookup.get(workerId)} wrapped in try/catch: {@code get}'s
     * {@code ResourceNotFoundException}, thrown from {@code WorkerLookupServiceImpl}'s own
     * {@code @Transactional} boundary, marks THIS method's ambient read transaction rollback-only the
     * instant it propagates out of that bean, poisoning the caller even though the exception looked
     * fully handled here. {@link WorkerLookupService#getAll} simply omits an id that doesn't resolve,
     * never throwing in the first place.
     */
    private WorkerSummary resolveWorkerOrNull(UUID workerId) {
        return workerLookup.getAll(List.of(workerId)).get(workerId);
    }
}
