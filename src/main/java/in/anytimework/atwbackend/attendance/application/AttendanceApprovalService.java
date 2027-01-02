package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.CreditedDayLock.LockedEdit;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustment;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustmentRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrection;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionRequestView;

/**
 * The attendance approvals queue (payroll redesign step 1h-2, plan §18 AL-2, AJ-14, AN-1..AN-4): lists the decisions
 * waiting for a person, counts them, and approves or rejects them one at a time or approves several at once. The
 * requests themselves are opened by {@link AttendanceService} (punches, forgotten check-outs) and
 * {@link ManualAttendanceService} (manual entries, units). Zero permission checks (the controller's job).
 *
 * <p><b>Who may decide.</b> Any admin holding {@code attendance.approve} (the controller checks it), except the maker
 * of the request: a manual entry, recorded units, and the overtime or week-off decisions a manual entry opened are
 * decided by a DIFFERENT admin (MS §7.4). A worker's punch and a forgotten check-out flag have no maker in that sense
 * (flagging is not entering attendance), so whoever flagged one may approve it. On billing day the system approves
 * what is still pending from earlier months ({@link #systemApprovePending}, plan §18 AL-7; the nightly job, step
 * 1h-4).</p>
 *
 * <p><b>What a decision does.</b> Approving a day-level request lets the day be paid; overtime may be approved for fewer
 * minutes, units for fewer units; a forgotten check-out may be moved earlier (never later than the pre-filled check-out:
 * the shift end, or the moment the assignment ended when that came earlier, plan §18 AO-Q3), the edit logged.
 * Rejecting (always with a reason) depends on the subject: a manual entry makes the day an absence (AN-2), a late
 * arrival or normal day stays paid but flagged (AN-3), overtime pays nothing, week-off work pays its hours without the
 * week-off extra, units pay 0 (AN-4). A rejected manual entry on a week-off date makes it an unworked week-off: no
 * absence, a Salary paid day off (plan §18 AP-3). A forgotten check-out can't be rejected (MS §0.4).</p>
 *
 * <p><b>Credited days (step 1h-3, plan §18 AP-6).</b> On a day payroll has already credited, only overtime, week-off
 * work and correction requests ({@link ApprovalSubject#decidableOnCreditedDay()}) can still be decided: overtime and
 * week-off work pay only their own extra credit, or none, and change no attendance fact. Any other request is refused
 * with 422 {@value DayCreditedException#DAY_CREDITED}, checked after locking the day and then the request (approve,
 * reject and each bulk item alike). A decision that leaves the day final has payroll credit it right after the commit
 * (AP-4).</p>
 *
 * <p><b>Correction requests (step 2a-2, plan §18 AS-44, AS-57, AS-58).</b> A {@link ApprovalSubject#CORRECTION} is
 * opened by {@link AttendanceCorrectionService} and decided here, by a DIFFERENT admin than its maker. Approving it
 * needs the fingerprint of the preview the checker reviewed; {@link AttendanceCorrectionService#approveLocked} then
 * writes the facts, posts the CORRECTION credits through payroll, marks it approved, sends the day event and moves the
 * settled mark back, all in this transaction (a 409 when the amounts changed since that preview rolls everything back).
 * Approving one that is already approved answers with what was posted and writes nothing (AS-58). Rejecting one only
 * records the rejection and its reason (AS-13). Bulk approval refuses every correction request item by item, and billing
 * day never approves one (AS-17).</p>
 *
 * <p><b>Locking.</b> Approve and reject lock the day's {@code attendance} row first, then the decision - the order every
 * writer uses, so two admins deciding the same day queue up instead of racing.</p>
 */
@Service
public class AttendanceApprovalService {

    private static final Logger log = LoggerFactory.getLogger(AttendanceApprovalService.class);

    /** Real, directly sortable columns of {@code attendance_approval}. */
    static final Set<String> ALLOWED_SORT = Set.of("requestedAt", "decidedAt", "subject", "status");

    /** The most requests one bulk approval takes. */
    public static final int MAX_BULK = 200;

    /** The longest rejection reason (the column's size). */
    public static final int MAX_REASON_LENGTH = 500;

    static final String UNEXPECTED_ERROR = "Unexpected error; see the server logs.";

    /** The 400 for a correction request approved without the fingerprint of the preview reviewed (AS-56, AS-57). */
    static final String CORRECTION_FINGERPRINT_REQUIRED = "A correction is approved with the fingerprint of the preview "
            + "you reviewed (fingerprint).";

    /** Bulk approval's item error for a correction request (AS-57): each is approved after reviewing its amounts. */
    static final String CORRECTION_NOT_IN_BULK = "A correction request is approved on its own, after reviewing its "
            + "amounts: open it and approve it.";

    private static final Pattern FINGERPRINT = Pattern.compile(AttendanceApproval.FINGERPRINT_PATTERN);

    private static final Sort OLDEST_FIRST = Sort.by(Sort.Order.asc("requestedAt"), Sort.Order.asc("id"));

    private final AttendanceApprovalRepository approvalRepository;
    private final AttendanceApprovals approvals;
    private final AttendanceRepository attendances;
    private final AttendanceAdjustmentRepository adjustments;
    private final AttendanceService attendanceService;
    private final CreditedDayLock creditedDayLock;
    /** The company festivals (step 2f): a festival is a day off like a week-off. */
    private final FestivalCalendar festivalCalendar;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final WorkerLookupService workerLookup;
    private final AdminActorLookupService adminActorLookup;
    /** Payroll's posted corrections, read once per page of the queue (AS-58). */
    private final PayrollCorrectionService payrollCorrections;
    /**
     * Applies an approved correction request. Looked up when first needed rather than injected, because the correction
     * service answers its submit with this service's queue item: the two depend on each other.
     */
    private final ObjectProvider<AttendanceCorrectionService> correctionService;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    public AttendanceApprovalService(AttendanceApprovalRepository approvalRepository, AttendanceApprovals approvals,
                                     AttendanceRepository attendances, AttendanceAdjustmentRepository adjustments,
                                     AttendanceService attendanceService, CreditedDayLock creditedDayLock,
                                     VacancyAssignmentLookupService assignmentLookup,
                                     WorkerLookupService workerLookup, AdminActorLookupService adminActorLookup,
                                     PayrollCorrectionService payrollCorrections,
                                     ObjectProvider<AttendanceCorrectionService> correctionService,
                                     FestivalCalendar festivalCalendar, Clock clock,
                                     PlatformTransactionManager transactionManager) {
        this.approvalRepository = approvalRepository;
        this.approvals = approvals;
        this.attendances = attendances;
        this.adjustments = adjustments;
        this.attendanceService = attendanceService;
        this.creditedDayLock = creditedDayLock;
        this.festivalCalendar = festivalCalendar;
        this.assignmentLookup = assignmentLookup;
        this.workerLookup = workerLookup;
        this.adminActorLookup = adminActorLookup;
        this.payrollCorrections = payrollCorrections;
        this.correctionService = correctionService;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * The queue: decisions matching the filters, oldest request first unless another sort is asked for. Pending ones by
     * default; {@code overdue} keeps only pending requests waiting 24 hours or more. The most specific of
     * vacancyApplicationId &gt; vacancyId &gt; companyId narrows it ({@link AssignmentIdFilter}).
     */
    @Transactional(readOnly = true)
    public PageResponse<AttendanceApprovalQueueItem> list(AttendanceApprovalSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        if (criteria.from() != null && criteria.to() != null && criteria.from().isAfter(criteria.to())) {
            throw new ValidationException("from must be on or before to.");
        }
        ApprovalStatus status = criteria.status() != null ? criteria.status() : ApprovalStatus.PENDING;
        boolean overdue = Boolean.TRUE.equals(criteria.overdue());
        if (overdue && status != ApprovalStatus.PENDING) {
            throw new ValidationException("overdue applies to pending requests only.");
        }
        List<Specification<AttendanceApproval>> predicates = new ArrayList<>();
        predicates.add(AttendanceApprovalSpecifications.hasStatus(status));
        if (criteria.subject() != null) {
            predicates.add(AttendanceApprovalSpecifications.hasSubject(criteria.subject()));
        }
        if (overdue) {
            predicates.add(AttendanceApprovalSpecifications.requestedAtOrBefore(
                    clock.instant().minus(AttendanceApprovals.OVERDUE_AFTER)));
        }
        Set<UUID> assignmentIds = AssignmentIdFilter.resolve(assignmentLookup, criteria.vacancyApplicationId(),
                criteria.vacancyId(), criteria.companyId());
        if (assignmentIds != null && assignmentIds.isEmpty()) {
            return PageResponse.from(Page.empty(pageable));
        }
        if (assignmentIds != null || criteria.from() != null || criteria.to() != null) {
            predicates.add(AttendanceApprovalSpecifications.onDays(assignmentIds, criteria.from(), criteria.to()));
        }
        // A requested sort gets the id as a last tie-breaker: requests opened together share one requestedAt, and paging
        // over a non-unique order could show one request on two pages and skip another.
        Sort sort = pageable.getSort().isSorted() ? pageable.getSort().and(Sort.by(Sort.Order.asc("id"))) : OLDEST_FIRST;
        Pageable sorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);
        Page<AttendanceApproval> page = approvalRepository.findAll(Specifications.allOf(predicates), sorted);
        Map<UUID, AttendanceApprovalQueueItem> items = queueItems(page.getContent()).stream()
                .collect(Collectors.toMap(i -> i.approval().id(), Function.identity()));
        return PageResponse.from(page.map(d -> items.get(d.getId())));
    }

    /** How many requests wait, and how many are overdue, in total and per subject, narrowed like {@link #list}. */
    @Transactional(readOnly = true)
    public AttendanceApprovalSummaryView summary(UUID companyId, UUID vacancyId, UUID vacancyApplicationId) {
        Instant overdueBefore = clock.instant().minus(AttendanceApprovals.OVERDUE_AFTER);
        Set<UUID> assignmentIds = AssignmentIdFilter.resolve(assignmentLookup, vacancyApplicationId, vacancyId, companyId);
        List<AttendanceApprovalRepository.SubjectCount> counts;
        if (assignmentIds == null) {
            counts = approvalRepository.countPendingBySubject(overdueBefore);
        } else if (assignmentIds.isEmpty()) {
            counts = List.of();
        } else {
            counts = approvalRepository.countPendingBySubjectForAssignments(overdueBefore, assignmentIds);
        }
        Map<ApprovalSubject, AttendanceApprovalRepository.SubjectCount> bySubject = counts.stream()
                .collect(Collectors.toMap(AttendanceApprovalRepository.SubjectCount::getSubject, Function.identity()));
        List<AttendanceApprovalSummaryView.SubjectCount> rows = Arrays.stream(ApprovalSubject.values())
                .map(s -> {
                    AttendanceApprovalRepository.SubjectCount c = bySubject.get(s);
                    return new AttendanceApprovalSummaryView.SubjectCount(s, c != null ? c.getPending() : 0,
                            c != null ? c.getOverdue() : 0);
                })
                .toList();
        long pending = rows.stream().mapToLong(AttendanceApprovalSummaryView.SubjectCount::pending).sum();
        long overdue = rows.stream().mapToLong(AttendanceApprovalSummaryView.SubjectCount::overdue).sum();
        return new AttendanceApprovalSummaryView(pending, overdue, rows);
    }

    /**
     * {@link #approve(UUID, UUID, Integer, BigDecimal, Instant, String)} without a fingerprint: every request but a
     * correction request, which is approved only with the fingerprint of the preview reviewed (400 without it).
     */
    @Transactional
    public AttendanceApprovalQueueItem approve(UUID approvalId, UUID adminId, Integer approvedMinutes,
                                               BigDecimal approvedUnits, Instant checkOutAt) {
        return approve(approvalId, adminId, approvedMinutes, approvedUnits, checkOutAt, null);
    }

    /**
     * Approves a pending request. The optional figures must match its subject (anything else is refused with 400):
     * {@code approvedMinutes} for overtime (1 to the minutes recorded; default all of them - reject it to pay none),
     * {@code approvedUnits} for units (0 to the units recorded; default all of them), and {@code checkOutAt} for a
     * forgotten check-out (between the check-in and its limit - the shift end, or the moment the assignment ended when
     * that came earlier, plan §18 AO-Q3; default the check-out as pre-filled; a change is logged). On a day payroll has
     * already credited only overtime (for fewer minutes too), week-off work and correction requests can be approved; any
     * other request is refused with 422 {@value DayCreditedException#DAY_CREDITED} (plan §18 AP-6).
     *
     * <p>A correction request (step 2a-2) is approved as it was submitted, so it takes none of the figures, and
     * {@code fingerprint} is required: the fingerprint of the preview the checker reviewed (400 without it, AS-56).
     * {@link AttendanceCorrectionService#approveLocked} applies it in this transaction; payroll refuses with 409 when the
     * amounts changed since that preview, and nothing is written. Approving a correction request already APPROVED or
     * SELF_APPROVED answers with the same queue item, what was posted read back from payroll, and writes nothing
     * (AS-58); one rejected, cancelled or replaced by a newer correction of the day gets the usual 422.
     * {@code fingerprint} on any other subject is refused with 400.</p>
     */
    @Transactional
    public AttendanceApprovalQueueItem approve(UUID approvalId, UUID adminId, Integer approvedMinutes,
                                               BigDecimal approvedUnits, Instant checkOutAt, String fingerprint) {
        Decided decided = approveLocked(approvalId, adminId, approvedMinutes, approvedUnits, checkOutAt, fingerprint,
                Purpose.APPROVE);
        return queueItem(decided);
    }

    /**
     * Rejects a pending request with its reason (required, at most {@value #MAX_REASON_LENGTH} characters) - see the
     * class Javadoc for what a rejection does per subject. A rejected manual entry makes the day an absence (excused
     * when leave covers it), clears its times, overtime and units, retires the day's other open requests, and counts
     * toward the auto-exit run of unexcused absences; on one of the assignment's week-off dates it makes the day an
     * unworked week-off instead ({@code WEEK_OFF}: no absence, nothing toward the auto-exit run, a Salary paid day off,
     * plan §18 AP-3). A manual entry whose day has a face-verified check-out can't be rejected: the worker was there
     * (correct it with a new entry instead, plan §18 AO-17). A rejected correction request changes nothing: the day
     * keeps its credited facts and pay, and the request keeps the reason (step 2a-2, AS-13); the day isn't offered to
     * payroll again. On a day payroll has already credited only overtime, week-off work and correction requests can be
     * rejected; any other request is refused with 422 {@value DayCreditedException#DAY_CREDITED} (AP-6).
     */
    @Transactional
    public AttendanceApprovalQueueItem reject(UUID approvalId, UUID adminId, String reason) {
        String stripped = reason == null ? "" : reason.strip();
        if (stripped.isEmpty()) {
            throw new ValidationException("A reason is required to reject a request.");
        }
        if (stripped.length() > MAX_REASON_LENGTH) {
            throw new ValidationException("The reason can be at most " + MAX_REASON_LENGTH + " characters.");
        }
        Decided locked = lockForDecision(approvalId, Decider.admin(adminId), Purpose.REJECT);
        AttendanceApproval decision = locked.decision();
        if (!decision.getSubject().rejectable()) {
            throw new BusinessRuleException("A forgotten check-out can't be rejected: approve it, moving the check-out "
                    + "earlier if the worker left before the shift end.");
        }
        Attendance day = locked.day();
        if (decision.getSubject() == ApprovalSubject.MANUAL_ENTRY && Boolean.TRUE.equals(day.getCheckOutFaceVerified())
                && day.getCheckOutAt() != null) {
            // Rejecting would make the day an absence and drop the punch: the worker was there (plan §18 AO-17).
            throw new BusinessRuleException("This day has a face-verified check-out ("
                    + attendanceService.timeText(day.getCheckOutAt()) + "), so the worker was there and the manual entry "
                    + "can't be rejected. To correct its check-in, enter the day again without a check-out (the face "
                    + "check-out stays), then decide that entry.");
        }
        Instant now = clock.instant();
        decision.reject(adminId, now, stripped);
        approvalRepository.save(decision);
        if (decision.isCorrection()) {
            // AS-13: the day keeps its credited facts and pay; nothing follows a rejected correction.
            return queueItem(locked);
        }
        if (decision.getSubject() == ApprovalSubject.MANUAL_ENTRY) {
            rejectManualEntry(day, locked.assignment(), now);
        }
        attendanceService.publishIfFinal(day, locked.assignment()); // plan §18 AP-4
        return queueItem(locked);
    }

    /**
     * Approves several requests as they stand (overtime and units in full, a forgotten check-out as pre-filled), each
     * in its own transaction: one that fails (already decided, the admin's own request, a day already credited to
     * payroll, ...) is reported with its message and the others still go through. A correction request always fails
     * with {@value #CORRECTION_NOT_IN_BULK} (AS-57): each is approved with the fingerprint of the amounts reviewed.
     */
    public BulkActionResult bulkApprove(List<UUID> approvalIds, UUID adminId) {
        if (approvalIds == null || approvalIds.isEmpty()) {
            throw new ValidationException("approvalIds is required.");
        }
        if (approvalIds.size() > MAX_BULK) {
            throw new ValidationException("At most " + MAX_BULK + " requests can be approved at once.");
        }
        int successCount = 0;
        List<BulkActionFailure> failures = new ArrayList<>();
        for (UUID approvalId : new LinkedHashSet<>(approvalIds)) {
            try {
                requiresNewTransaction.executeWithoutResult(status ->
                        approveLocked(approvalId, adminId, null, null, null, null, Purpose.BULK_APPROVE));
                successCount++;
            } catch (ApplicationException e) {
                failures.add(new BulkActionFailure(approvalId, e.getMessage()));
            } catch (RuntimeException e) {
                log.error("Bulk attendance approval failed for request {}", approvalId, e);
                failures.add(new BulkActionFailure(approvalId, UNEXPECTED_ERROR));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    private Decided approveLocked(UUID approvalId, UUID adminId, Integer approvedMinutes, BigDecimal approvedUnits,
                                  Instant checkOutAt, String fingerprint, Purpose purpose) {
        Decided locked = lockForDecision(approvalId, Decider.admin(adminId), purpose);
        if (locked.alreadyApproved()) {
            return locked; // AS-58: a retried approval of a correction request; nothing is written
        }
        AttendanceApproval decision = locked.decision();
        if (fingerprint != null && !decision.isCorrection()) {
            throw new ValidationException(doesNotApply("fingerprint", decision));
        }
        Instant now = clock.instant();
        switch (decision.getSubject()) {
            case CORRECTION -> {
                approveCorrection(locked, adminId, approvedMinutes, approvedUnits, checkOutAt, fingerprint);
                // The correction service saved the decision, sent the day event when it may (AS-33, AS-54) and
                // followed up; nothing more to do here.
                return locked;
            }
            case OVERTIME -> {
                requireNone(decision, approvedUnits, "approvedUnits", checkOutAt, "checkOutAt");
                int requested = decision.getRequestedMinutes();
                int minutes = approvedMinutes != null ? approvedMinutes : requested;
                if (minutes < 1 || minutes > requested) {
                    throw new ValidationException("approvedMinutes must be between 1 and the " + requested
                            + " minutes recorded; reject the overtime to pay none.");
                }
                decision.approve(adminId, now, minutes, null);
            }
            case UNITS -> {
                requireNone(decision, approvedMinutes, "approvedMinutes", checkOutAt, "checkOutAt");
                BigDecimal requested = decision.getRequestedUnits();
                BigDecimal units = approvedUnits != null ? approvedUnits : requested;
                UnitsLimits.require(units, "approvedUnits"); // the request's own @Digits limits, checked here too
                if (units.signum() < 0 || units.compareTo(requested) > 0) {
                    throw new ValidationException("approvedUnits must be between 0 and the "
                            + requested.stripTrailingZeros().toPlainString() + " units recorded.");
                }
                decision.approve(adminId, now, null, units);
            }
            case FORGOTTEN_CHECKOUT -> {
                requireNone(decision, approvedMinutes, "approvedMinutes", approvedUnits, "approvedUnits");
                if (checkOutAt != null && !checkOutAt.equals(locked.day().getCheckOutAt())) {
                    moveForgottenCheckOut(locked.day(), locked.assignment(), checkOutAt, adminId);
                }
                decision.approve(adminId, now, null, null);
            }
            default -> {
                requireAsItIs(decision, approvedMinutes, approvedUnits, checkOutAt);
                decision.approve(adminId, now, null, null);
            }
        }
        approvalRepository.save(decision);
        attendanceService.publishIfFinal(locked.day(), locked.assignment()); // plan §18 AP-4
        return locked;
    }

    /**
     * A pending correction request approved by a checker (step 2a-2, plan §18 AS-56, AS-57): exactly as it was
     * submitted, so it takes no figures, and only with the fingerprint of the preview the checker reviewed (both 400).
     * {@link AttendanceCorrectionService#approveLocked} does the rest under the locks already held: it checks the day
     * again, writes the facts, posts the CORRECTION credits (409 when the amounts changed since that preview), marks the
     * request approved, sends the day event and follows up, in this transaction.
     */
    private void approveCorrection(Decided locked, UUID adminId, Integer approvedMinutes, BigDecimal approvedUnits,
                                   Instant checkOutAt, String fingerprint) {
        AttendanceApproval decision = locked.decision();
        requireAsItIs(decision, approvedMinutes, approvedUnits, checkOutAt);
        if (fingerprint == null) {
            throw new ValidationException(CORRECTION_FINGERPRINT_REQUIRED);
        }
        if (!FINGERPRINT.matcher(fingerprint).matches()) {
            // The request's own @Pattern, checked here too: payroll would refuse a malformed one with a 500.
            throw new ValidationException("fingerprint must be the 64 lower-case hexadecimal characters of the "
                    + "preview you reviewed.");
        }
        correctionService.getObject().approveLocked(decision, locked.day(), locked.assignment(), adminId, fingerprint,
                false);
    }

    /**
     * Locks the request's day, then the request (the order every writer uses), and checks it may be decided now: it must
     * still be pending, the day must not be credited to payroll yet unless the request may be decided on a credited day
     * (overtime, week-off work and correction requests, plan §18 AP-6, AS-57; read under both locks), and a maker never
     * decides their own request (except a forgotten check-out flag). The system (billing day) passes every check an
     * admin passes except the last two that are about a person: it needs no signed-in admin and is nobody's maker.
     *
     * <p>A correction request (step 2a-2) has two rules of its own, checked first, right after the locks: bulk approval
     * refuses it (AS-57), and approving the day's current one when it is already APPROVED or SELF_APPROVED returns it
     * marked {@link Decided#alreadyApproved()} instead of refusing it (AS-58). No day lock is taken: deciding inserts no
     * attendance row, and the global order allows the row, then the request, then payroll's locks.</p>
     */
    private Decided lockForDecision(UUID approvalId, Decider decider, Purpose purpose) {
        if (!decider.system() && decider.adminId() == null) {
            throw new BusinessRuleException("Only a signed-in admin can decide attendance requests.");
        }
        UUID attendanceId = approvalRepository.findAttendanceIdById(approvalId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance request not found"));
        Attendance day = attendances.findByIdForUpdate(attendanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
        AttendanceApproval decision = approvalRepository.findByIdForUpdate(approvalId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance request not found"));
        if (decision.isCorrection() && purpose == Purpose.BULK_APPROVE) {
            throw new BusinessRuleException(CORRECTION_NOT_IN_BULK);
        }
        if (decision.isCorrection() && purpose == Purpose.APPROVE && decision.isCurrent()
                && approvedByAPerson(decision)) {
            // A retried approval answers with what was posted (AS-58); a rejected, cancelled or replaced (superseded by
            // a newer correction of the day) one still gets the refusal below.
            return new Decided(decision, day, assignmentLookup.get(day.getVacancyApplicationId()), true);
        }
        if (!decision.isPending()) {
            throw new BusinessRuleException("This request is no longer waiting for a decision (it is "
                    + decision.getStatus() + ").");
        }
        if (!decision.getSubject().decidableOnCreditedDay()) {
            // Overtime and week-off work pay only their own extra credit, and a correction exists only for a credited
            // day: they can still be decided on one.
            creditedDayLock.requireNotCredited(day.getVacancyApplicationId(), day.getAttendanceDate(),
                    LockedEdit.DECISION);
        }
        if (!decider.system() && decision.getSubject() != ApprovalSubject.FORGOTTEN_CHECKOUT
                && Objects.equals(decision.getRequestedByAdminId(), decider.adminId())) {
            throw new BusinessRuleException("You made this request, so a different admin must decide it.");
        }
        VacancyAssignmentSummary assignment = assignmentLookup.get(day.getVacancyApplicationId());
        return new Decided(decision, day, assignment, false);
    }

    /** Approved by an admin, or by its maker at submit: the two ways a correction request is approved (AS-58). */
    private static boolean approvedByAPerson(AttendanceApproval decision) {
        return decision.getStatus() == ApprovalStatus.APPROVED || decision.getStatus() == ApprovalStatus.SELF_APPROVED;
    }

    /**
     * Billing day (plan §18 AL-7, AJ-15; run by the nightly job, payroll redesign step 1h-4): approves every request
     * still pending on a day before {@code before} (the 1st of the billing month, so every earlier month) as it was
     * recorded - overtime and units in full, a forgotten check-out as pre-filled (never reset to the shift end: an ended
     * assignment's pre-fill can be earlier, AO-Q3), late arrivals, normal days, week-off work and manual entries - each
     * saved as {@code SYSTEM_APPROVED}. Each request goes the way an admin's approval goes, with the system as the
     * decider ({@link #lockForDecision}): its day and then the request are locked, it must still be pending, a day
     * already credited to payroll refuses all but overtime and week-off work (AP-6), and a day left final is credited
     * right after the commit (AP-4). Never a bulk UPDATE. Correction requests are never on the list (AS-17): their day
     * is already paid, and a person approves them after reviewing their amounts.
     *
     * <p>Each request in its own transaction: one that can't be approved any more (decided after the list was read, a
     * credited day) is skipped and logged, one that fails unexpectedly is logged with its error, and the others still
     * go through. Deliberately not {@code @Transactional} itself.</p>
     */
    public SystemApprovals systemApprovePending(LocalDate before) {
        Objects.requireNonNull(before, "before");
        List<UUID> pendingIds = approvalRepository.findPendingIdsOnDaysBefore(before);
        int approved = 0;
        int skipped = 0;
        int failed = 0;
        for (UUID approvalId : pendingIds) {
            try {
                systemApprove(approvalId);
                approved++;
            } catch (ApplicationException e) {
                skipped++;
                log.warn("Billing-day approval skipped attendance request {}: {}", approvalId, e.getMessage());
            } catch (RuntimeException e) {
                failed++;
                log.error("Billing-day approval failed for attendance request {}", approvalId, e);
            }
        }
        return new SystemApprovals(pendingIds.size(), approved, skipped, failed);
    }

    /** One request approved by the system, in its own transaction (see {@link #systemApprovePending}). */
    void systemApprove(UUID approvalId) {
        requiresNewTransaction.executeWithoutResult(status -> {
            Decided locked = lockForDecision(approvalId, Decider.SYSTEM, Purpose.SYSTEM_APPROVE);
            if (!locked.decision().getSubject().systemApprovable()) {
                // Never on the work list (AS-17); refused here too, as the entity and V84's CHECK do.
                throw new IllegalStateException("A " + locked.decision().getSubject()
                        + " request is never approved by the system");
            }
            locked.decision().systemApprove(clock.instant());
            approvalRepository.save(locked.decision());
            attendanceService.publishIfFinal(locked.day(), locked.assignment()); // plan §18 AP-4
        });
    }

    /**
     * A forgotten check-out moved earlier on approval (TR-ATT-31, AJ-13), logged: between the check-in and the day's limit
     * ({@link AttendanceService#forgottenCheckoutLimit}: the shift end, or the moment the assignment ended when that came
     * earlier, plan §18 AO-Q3 - where the flag pre-filled it), so never later than the pre-fill.
     */
    private void moveForgottenCheckOut(Attendance day, VacancyAssignmentSummary assignment, Instant checkOutAt,
                                       UUID adminId) {
        ForgottenCheckoutLimit limit = attendanceService.forgottenCheckoutLimit(day.getAttendanceDate(), assignment);
        if (checkOutAt.isBefore(day.getCheckInAt()) || checkOutAt.isAfter(limit.at())) {
            throw new BusinessRuleException("A forgotten check-out must be between the check-in ("
                    + attendanceService.timeText(day.getCheckInAt()) + ") and " + limit.label() + " ("
                    + attendanceService.timeText(limit.at()) + ").");
        }
        String oldValue = day.getCheckOutAt() == null ? null : day.getCheckOutAt().toString();
        adjustments.save(new AttendanceAdjustment(day.getId(), "check_out_at", oldValue, checkOutAt.toString(), adminId,
                null));
        day.editCheckOutAt(checkOutAt);
        attendances.save(day);
    }

    /**
     * A rejected manual entry (plan §18 AN-2): the day becomes an absence, its other open requests are retired (nothing
     * is left to decide), and an unexcused absence is checked against the auto-exit run, like the close-out does. Never
     * a day-1 no-show: the worker is known to the company. On one of the assignment's week-off dates the day becomes
     * an unworked week-off instead ({@code WEEK_OFF}, plan §18 AP-3): the worker owed no work that day, so it is no
     * absence (leave isn't asked, nothing counts toward the auto-exit run) and a Salary assignment is paid the day off.
     * A festival is a day off alike (step 2f, plan §18 AY-5, AY-7).
     */
    private void rejectManualEntry(Attendance day, VacancyAssignmentSummary assignment, Instant now) {
        LocalDate date = day.getAttendanceDate();
        AttendanceStatus outcome = festivalCalendar.dayOff(assignment, date)
                ? AttendanceStatus.WEEK_OFF
                : attendanceService.absenceStatus(day.getVacancyApplicationId(), date);
        day.rejectManualEntry(outcome);
        attendances.save(day);
        approvals.supersede(day.getId(), EnumSet.complementOf(EnumSet.of(ApprovalSubject.MANUAL_ENTRY)), now);
        if (outcome == AttendanceStatus.ABSENT_UNEXCUSED) {
            attendanceService.endIfAbsenceStreak(assignment, date);
        }
    }

    private static void requireNone(AttendanceApproval decision, Object first, String firstName, Object second,
                                    String secondName) {
        if (first != null || second != null) {
            throw new ValidationException(doesNotApply(first != null ? firstName : secondName, decision));
        }
    }

    /** A request approved exactly as it stands takes none of the figures (400 otherwise). */
    private static void requireAsItIs(AttendanceApproval decision, Integer approvedMinutes, BigDecimal approvedUnits,
                                      Instant checkOutAt) {
        if (approvedMinutes != null || approvedUnits != null || checkOutAt != null) {
            throw new ValidationException("A " + decision.getSubject() + " request is approved as it is: "
                    + "approvedMinutes, approvedUnits and checkOutAt don't apply.");
        }
    }

    /** The 400 for a field sent with a request of another subject: "field doesn't apply to a SUBJECT request." */
    private static String doesNotApply(String field, AttendanceApproval decision) {
        return field + " doesn't apply to " + (decision.getSubject() == ApprovalSubject.OVERTIME ? "an " : "a ")
                + decision.getSubject() + " request.";
    }

    // --------------------------------------------------------------------------------------------- queue items

    private AttendanceApprovalQueueItem queueItem(Decided decided) {
        return queueItem(decided.decision(), decided.day(), decided.assignment());
    }

    /**
     * One request's queue item, from its day and assignment already read (under the caller's locks). Package-private
     * for {@link AttendanceCorrectionService}, which answers a submitted correction request with it (step 2a-2).
     */
    public AttendanceApprovalQueueItem queueItem(AttendanceApproval decision, Attendance day,
                                          VacancyAssignmentSummary assignment) {
        return queueItems(List.of(decision), Map.of(day.getId(), day),
                Map.of(assignment.vacancyApplicationId(), assignment)).getFirst();
    }

    /**
     * Queue items for a page of decisions: the days, assignments, workers, admin names and posted corrections read
     * once per page.
     */
    private List<AttendanceApprovalQueueItem> queueItems(List<AttendanceApproval> decisions) {
        if (decisions.isEmpty()) {
            return List.of();
        }
        Map<UUID, Attendance> days = attendances.findAllById(
                        decisions.stream().map(AttendanceApproval::getAttendanceId).distinct().toList()).stream()
                .collect(Collectors.toMap(Attendance::getId, Function.identity()));
        Map<UUID, VacancyAssignmentSummary> assignments = assignmentLookup.getAll(
                days.values().stream().map(Attendance::getVacancyApplicationId).distinct().toList());
        return queueItems(decisions, days, assignments);
    }

    private List<AttendanceApprovalQueueItem> queueItems(List<AttendanceApproval> decisions, Map<UUID, Attendance> days,
                                                         Map<UUID, VacancyAssignmentSummary> assignments) {
        Map<UUID, WorkerSummary> workers = workerLookup.getAll(
                assignments.values().stream().map(VacancyAssignmentSummary::workerId).distinct().toList());
        Set<UUID> adminIds = AttendanceApprovals.adminIds(decisions);
        Map<UUID, String> names = adminIds.isEmpty() ? Map.of() : adminActorLookup.findNames(adminIds);
        Map<UUID, PostedCorrection> posted = postedCorrections(decisions);
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock);
        return decisions.stream().map(d -> {
            Attendance day = days.get(d.getAttendanceId());
            VacancyAssignmentSummary assignment = day != null ? assignments.get(day.getVacancyApplicationId()) : null;
            WorkerSummary worker = assignment != null ? workers.get(assignment.workerId()) : null;
            return new AttendanceApprovalQueueItem(AttendanceApprovals.view(d, names, now),
                    day != null ? day.getVacancyApplicationId() : null,
                    assignment != null ? assignment.vacancyId() : null,
                    assignment != null ? assignment.companyId() : null,
                    assignment != null ? assignment.workerId() : null,
                    worker != null ? worker.workerCode() : "Unknown worker",
                    worker != null ? worker.fullName() : "Unknown worker",
                    day != null ? day.getAttendanceDate() : null,
                    day != null ? day.getStatus() : null,
                    day != null ? day.getEntryMethod() : null,
                    day != null ? day.getCheckInAt() : null,
                    day != null ? day.getCheckOutAt() : null,
                    day != null && day.isCheckOutPrefilled(),
                    day != null ? day.getOvertimeMinutes() : null,
                    day != null ? day.getUnitsCompleted() : null,
                    correctionView(d, day, today, posted));
        }).toList();
    }

    /**
     * What payroll posted for the approved correction requests among {@code decisions} (AS-58), read in ONE call for the
     * whole page, and not at all when the page has none.
     */
    private Map<UUID, PostedCorrection> postedCorrections(List<AttendanceApproval> decisions) {
        List<UUID> approvedCorrectionIds = decisions.stream()
                .filter(d -> d.isCorrection() && approvedByAPerson(d))
                .map(AttendanceApproval::getId)
                .toList();
        return approvedCorrectionIds.isEmpty() ? Map.of() : payrollCorrections.findPosted(approvedCorrectionIds);
    }

    /**
     * A correction request's details for its queue item: its stored facts and amounts, how old its day is (whole days
     * from the day to today, in IST, AS-19), and what payroll posted for it once approved. Null for every other
     * subject, and for a day no longer found (as the item's other day fields are).
     */
    private static CorrectionRequestView correctionView(AttendanceApproval decision, Attendance day, LocalDate today,
                                                        Map<UUID, PostedCorrection> posted) {
        if (!decision.isCorrection() || day == null) {
            return null;
        }
        return CorrectionRequestView.of(decision, ChronoUnit.DAYS.between(day.getAttendanceDate(), today),
                posted.get(decision.getId()));
    }

    /**
     * A request locked for its decision, with its day and the day's assignment.
     *
     * @param alreadyApproved a correction request approved before (a retried approval, AS-58): answered as it stands,
     *                        nothing written
     */
    private record Decided(AttendanceApproval decision, Attendance day, VacancyAssignmentSummary assignment,
                           boolean alreadyApproved) {
    }

    /**
     * What a request is locked for: each has its own rules for a correction request (step 2a-2) - only
     * {@link #APPROVE} may answer one already approved (AS-58), {@link #BULK_APPROVE} refuses it (AS-57), and
     * {@link #SYSTEM_APPROVE} never gets one (AS-17).
     */
    private enum Purpose {
        APPROVE,
        BULK_APPROVE,
        REJECT,
        SYSTEM_APPROVE
    }

    /** Who decides a request: a signed-in admin, or the system on billing day (plan §18 AL-7). */
    private record Decider(UUID adminId, boolean system) {

        static final Decider SYSTEM = new Decider(null, true);

        static Decider admin(UUID adminId) {
            return new Decider(adminId, false);
        }
    }

    /**
     * What one billing-day run did ({@link #systemApprovePending}).
     *
     * @param pending  requests pending on the earlier months' days when the run started
     * @param approved approved by the system
     * @param skipped  not approved because they could no longer be (decided meanwhile, a credited day); each logged
     * @param failed   failed unexpectedly; each logged with its error
     */
    public record SystemApprovals(int pending, int approved, int skipped, int failed) {
    }
}
