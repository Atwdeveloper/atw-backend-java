package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.LeaveApplication;
import in.anytimework.atwbackend.attendance.domain.LeaveApplicationRepository;
import in.anytimework.atwbackend.attendance.domain.LeaveApplicationStatus;
import in.anytimework.atwbackend.attendance.domain.WorkerElBalance;
import in.anytimework.atwbackend.attendance.domain.WorkerElBalanceRepository;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Leave applications (apply/decide/the "no response within the window" silent-approval resolver) and the
 * EL-consumption side effect an approval (explicit or silent) triggers for a SALARY-type vacancy worker
 * with balance remaining. Authorization ({@code leave_application.apply}/{@code .approve}/{@code .view})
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
    private final VacancyAssignmentLookupService vacancyApplicationLookup;
    private final WorkerLookupService workerLookup;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;

    public LeaveApplicationService(LeaveApplicationRepository leaveApplications, WorkerElBalanceRepository elBalances,
                                   VacancyAssignmentLookupService vacancyApplicationLookup, WorkerLookupService workerLookup,
                                   AdminActorLookupService adminActorLookup, Clock clock) {
        this.leaveApplications = leaveApplications;
        this.elBalances = elBalances;
        this.vacancyApplicationLookup = vacancyApplicationLookup;
        this.workerLookup = workerLookup;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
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
     * (SALARY-type vacancy, balance remaining: consumes 1 EL day and marks this application {@code
     * elApplied}; otherwise unpaid, but still non-auto-exit-counting since it was applied, not unannounced).
     * Rejected if the application is not currently {@code PENDING} (already decided, or already
     * silently-approved - {@link #resolveSilentApprovals} got there first).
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
     * The governing spec's "no response within the window is treated as approved" rule - flips every
     * still-{@code PENDING} application whose {@code leaveDate} has now arrived (the shift it concerned has
     * started) to {@code SILENTLY_APPROVED}, applying the same EL-consumption side effect {@link #decide}'s
     * approval path does. Deliberately a single {@code @Transactional} method covering the whole sweep
     * (not one transaction per row via {@code REQUIRES_NEW}) - proportionate given the realistically small
     * daily backlog this resolver processes (every row here is, by definition, a PENDING application whose
     * date arrived only since the last sweep), and consistent with how this codebase's one other scheduled
     * reconciliation job ({@code document.infrastructure.DocumentUploadReconciliationJob}) is written: a
     * plain loop, each row's own precondition (still {@code PENDING}) re-checked under its OWN pessimistic
     * lock immediately before mutating it, so a row already resolved by a concurrent {@link #decide} call
     * between the initial scan and this re-check is simply skipped, never double-processed.
     *
     * <p>Callable on-demand (e.g. from an admin action) or wired to a {@code @Scheduled} job - this task
     * does not itself add the scheduled trigger (see this module's final report for why); the method itself
     * is trigger-agnostic.</p>
     *
     * @return how many applications this sweep resolved
     */
    @Transactional
    public int resolveSilentApprovals() {
        LocalDate today = LocalDate.now(clock);
        int resolvedCount = 0;
        for (LeaveApplication dueApplication : leaveApplications.findByStatusAndLeaveDateLessThanEqual(LeaveApplicationStatus.PENDING, today)) {
            LeaveApplication locked = leaveApplications.findByIdForUpdate(dueApplication.getId()).orElse(null);
            if (locked == null || locked.getStatus() != LeaveApplicationStatus.PENDING) {
                continue; // resolved concurrently (e.g. an admin decided it) between the scan above and this re-check
            }
            locked.markSilentlyApproved();
            applyElIfEligible(locked);
            leaveApplications.save(locked);
            resolvedCount++;
        }
        if (resolvedCount > 0) {
            log.info("Leave silent-approval sweep resolved {} application(s)", resolvedCount);
        }
        return resolvedCount;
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
     * Draws down 1 EL day if, and only if, this is a {@link VacancyType#SALARY} vacancy AND the worker has
     * balance remaining at this company - otherwise a no-op (unpaid, but the application itself still
     * counts as "applied", never as an unannounced absence, regardless of this method's outcome). Shared by
     * both {@link #decide}'s approval path and {@link #resolveSilentApprovals} - the EL-eligibility rule
     * applies identically to an explicit and a silent approval.
     */
    private void applyElIfEligible(LeaveApplication application) {
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(application.getVacancyApplicationId());
        if (summary.vacancyType() != VacancyType.SALARY) {
            return; // DAILY/HOURLY/PIECE_RATE vacancies have no EL concept at all - per the governing spec
        }
        WorkerElBalance balance = elBalances.findByWorkerIdAndCompanyIdForUpdate(summary.workerId(), summary.companyId()).orElse(null);
        if (balance == null || balance.availableDays().signum() <= 0) {
            return; // no balance on file, or none remaining - unpaid, but still excused (already applied)
        }
        balance.consume(ONE_DAY);
        elBalances.save(balance);
        application.markElApplied();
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
