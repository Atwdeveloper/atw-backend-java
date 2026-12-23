package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The two reports the governing spec asks for: a daily attendance listing and a monthly register grid -
 * both PLAIN, paginated-or-bounded query endpoints against the {@code attendance} table, never any
 * aggregation/export/BI system. {@code attendance} itself only carries {@code vacancyApplicationId}
 * (never a company/vacancy/worker id directly - see {@link Attendance}'s own class Javadoc), so a
 * "by vacancy" or "by company" filter is resolved into the underlying set of {@code
 * vacancyApplicationId}s via {@code vacancy.application.lookup.VacancyAssignmentLookupService} first -
 * this codebase's standing cross-module-reference convention, never a direct reach into the vacancy
 * module's own repositories. Each row carries the day's current decisions (payroll redesign step 1h-2), read for the
 * whole page in one query, and whether its day is already credited to payroll (step 1h-3, plan §18 AP-6), read for the
 * whole page in one more query.
 */
@Service
@Transactional(readOnly = true)
public class AttendanceReportService {

    private final AttendanceRepository attendances;
    private final AttendanceApprovals approvals;
    private final CreditedDayLock creditedDayLock;
    private final VacancyAssignmentLookupService vacancyApplicationLookup;
    private final WorkerLookupService workerLookup;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;

    public AttendanceReportService(AttendanceRepository attendances, AttendanceApprovals approvals,
                                   CreditedDayLock creditedDayLock,
                                   VacancyAssignmentLookupService vacancyApplicationLookup,
                                   WorkerLookupService workerLookup, AdminActorLookupService adminActorLookup,
                                   Clock clock) {
        this.attendances = attendances;
        this.approvals = approvals;
        this.creditedDayLock = creditedDayLock;
        this.vacancyApplicationLookup = vacancyApplicationLookup;
        this.workerLookup = workerLookup;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
    }

    /**
     * Every attendance row for one calendar date ({@code attendanceDate} is REQUIRED - this report is
     * never "every attendance row ever", only ever one day's worth), optionally narrowed to one
     * assignment, one vacancy posting (every worker ever assigned to it), or one company (every vacancy
     * posting it owns) - the MOST SPECIFIC id filter given wins (application &gt; vacancy &gt; company);
     * see {@link AssignmentIdFilter}.
     */
    public PageResponse<AttendanceView> dailyReport(AttendanceSearchCriteria criteria, Pageable pageable) {
        if (criteria.attendanceDate() == null) {
            throw new ValidationException("attendanceDate is required.");
        }
        List<Specification<Attendance>> predicates = new ArrayList<>();
        predicates.add(AttendanceSpecifications.hasAttendanceDate(criteria.attendanceDate()));
        if (criteria.status() != null) {
            predicates.add(AttendanceSpecifications.hasStatus(criteria.status()));
        }
        Set<UUID> idFilter = AssignmentIdFilter.resolve(vacancyApplicationLookup, criteria.vacancyApplicationId(),
                criteria.vacancyId(), criteria.companyId());
        if (idFilter != null) {
            // A filter was requested but resolved to nothing (e.g. an unknown/empty vacancy) - matches
            // zero rows by definition; skip the query entirely rather than send an empty SQL IN-list.
            if (idFilter.isEmpty()) {
                return PageResponse.from(Page.empty(pageable));
            }
            predicates.add(AttendanceSpecifications.hasVacancyApplicationIdIn(idFilter));
        }
        Page<Attendance> page = attendances.findAll(Specifications.allOf(predicates), pageable);
        BatchContext ctx = resolveBatchContext(page.getContent());
        return PageResponse.from(page.map(a -> toView(a, ctx)));
    }

    /**
     * One worker's or one assignment's attendance across a calendar month, oldest first - exactly one of
     * {@code vacancyApplicationId}/{@code workerId} must be given. For a worker, resolves every assignment
     * ({@code vacancy_application_id}) they have EVER held (not just a currently-active one - a worker who
     * changed assignments mid-month should still see both in the same grid) via {@code
     * VacancyAssignmentLookupService#applicationIdsForWorker}. Not paginated - bounded by a calendar
     * month's own day count (at most 31 rows), consistent with "plain query, no aggregation system".
     */
    public List<AttendanceView> monthlyRegister(UUID vacancyApplicationId, UUID workerId, YearMonth month) {
        if (month == null) {
            throw new ValidationException("month is required.");
        }
        if ((vacancyApplicationId == null) == (workerId == null)) {
            throw new ValidationException("Exactly one of vacancyApplicationId or workerId must be given.");
        }
        List<UUID> vacancyApplicationIds;
        if (vacancyApplicationId != null) {
            if (!vacancyApplicationLookup.exists(vacancyApplicationId)) {
                throw new ResourceNotFoundException("Vacancy application not found");
            }
            vacancyApplicationIds = List.of(vacancyApplicationId);
        } else {
            vacancyApplicationIds = vacancyApplicationLookup.applicationIdsForWorker(workerId);
        }
        if (vacancyApplicationIds.isEmpty()) {
            return List.of();
        }
        List<Attendance> rows = attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                vacancyApplicationIds, month.atDay(1), month.atEndOfMonth());
        BatchContext ctx = resolveBatchContext(rows);
        return rows.stream().map(a -> toView(a, ctx)).toList();
    }

    /** Everything {@link #toView} needs, resolved ONCE per whole page/range - never once per row. */
    private record BatchContext(Map<UUID, VacancyAssignmentSummary> appSummaries, Map<UUID, WorkerSummary> workers,
                                Map<UUID, List<AttendanceApproval>> decisions, Map<UUID, String> adminNames,
                                Map<UUID, Set<LocalDate>> credited, Instant now) {
    }

    private BatchContext resolveBatchContext(List<Attendance> rows) {
        List<UUID> assignmentIds = rows.stream().map(Attendance::getVacancyApplicationId).distinct().toList();
        Map<UUID, VacancyAssignmentSummary> appSummaries = vacancyApplicationLookup.getAll(assignmentIds);
        Map<UUID, WorkerSummary> workers = resolveWorkers(
                appSummaries.values().stream().map(VacancyAssignmentSummary::workerId).distinct().toList());
        Map<UUID, List<AttendanceApproval>> decisions = approvals.currentByDay(
                rows.stream().map(Attendance::getId).toList());
        Set<UUID> adminIds = AttendanceApprovals.adminIds(decisions.values().stream().flatMap(List::stream).toList());
        Map<UUID, String> adminNames = adminIds.isEmpty() ? Map.of() : adminActorLookup.findNames(adminIds);
        return new BatchContext(appSummaries, workers, decisions, adminNames, creditedDays(rows, assignmentIds),
                clock.instant());
    }

    /**
     * Which of the rows' days are already credited to payroll (plan §18 AP-6): ONE query for the whole page or month,
     * over its assignments from its earliest to its latest date, and none at all when there are no rows. A read needs
     * no lock: a day credited a moment later simply shows as credited on the next read.
     */
    private Map<UUID, Set<LocalDate>> creditedDays(List<Attendance> rows, List<UUID> assignmentIds) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        LocalDate from = rows.stream().map(Attendance::getAttendanceDate).min(Comparator.naturalOrder()).orElseThrow();
        LocalDate to = rows.stream().map(Attendance::getAttendanceDate).max(Comparator.naturalOrder()).orElseThrow();
        return creditedDayLock.creditedDates(assignmentIds, from, to);
    }

    private static AttendanceView toView(Attendance attendance, BatchContext ctx) {
        VacancyAssignmentSummary appSummary = ctx.appSummaries().get(attendance.getVacancyApplicationId());
        UUID workerId = appSummary != null ? appSummary.workerId() : null;
        WorkerSummary worker = workerId != null ? ctx.workers().get(workerId) : null;
        return new AttendanceView(attendance.getId(), attendance.getVacancyApplicationId(), workerId,
                worker != null ? worker.workerCode() : "Unknown worker", worker != null ? worker.fullName() : "Unknown worker",
                attendance.getAttendanceDate(), attendance.getStatus(), attendance.getEntryMethod(), attendance.getCheckInAt(),
                attendance.getCheckOutAt(), attendance.isCheckOutPrefilled(), attendance.getOvertimeMinutes(),
                attendance.isBulkEntry(), attendance.getUnitsCompleted(),
                ctx.credited().getOrDefault(attendance.getVacancyApplicationId(), Set.of())
                        .contains(attendance.getAttendanceDate()),
                AttendanceApprovals.views(ctx.decisions().getOrDefault(attendance.getId(), List.of()), ctx.adminNames(),
                        ctx.now()));
    }

    /**
     * One {@link WorkerLookupService#getAll} call, never one lookup per id - deliberately NOT a loop
     * calling {@link WorkerLookupService#get} per id inside a try/catch: {@code get}'s
     * {@code ResourceNotFoundException}, thrown from {@code WorkerLookupServiceImpl}'s own
     * {@code @Transactional} boundary, marks THIS method's ambient read transaction rollback-only the
     * instant it propagates out of that bean, poisoning the whole report even though the exception
     * looked fully handled here (same failure {@code VacancyApplicationService.resolveWorkers} hit from
     * the identical pattern). {@code getAll} simply omits an id that doesn't resolve, so a worker later
     * soft-deleted still can't fail the whole report, without ever throwing in the first place.
     */
    private Map<UUID, WorkerSummary> resolveWorkers(List<UUID> workerIds) {
        return workerLookup.getAll(workerIds.stream().distinct().toList());
    }
}
