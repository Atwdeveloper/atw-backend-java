package in.anytimework.atwbackend.attendance.correction.application;

import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.AssignmentPayContext;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionFactsCheck.DayState;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionFactsCheck.Facts;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionFactsCheck.Wanted;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionPreviewView.SelfApproval;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionWriteBack.Simulation;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustment;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustmentRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalQueueItem;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovals;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.application.AttendanceSettingService;
import in.anytimework.atwbackend.attendance.application.CreditedDayLock;
import in.anytimework.atwbackend.attendance.application.ManualEntryRules;
import in.anytimework.atwbackend.attendance.application.SalaryMonthChangedEvent;

import static in.anytimework.atwbackend.attendance.correction.application.CorrectionFactsCheck.paidUnits;
import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.inr;
import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.numberText;
import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.orZero;
import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.sameNumber;
import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.text;

/**
 * Corrections of a day already credited to payroll (payroll redesign step 2a-2, plan §18 AS-43 to AS-61; TRD
 * TR-PAY-01, spec §0.4, §9.5). A credited day's attendance is locked ({@link CreditedDayLock}); it changes only through a
 * correction request, which a maker previews, submits, and a second admin (the checker) approves. On approval the day's
 * facts are written and payroll posts the pay difference as CORRECTION credits ({@link PayrollCorrectionService}), in
 * one transaction. On a Salary assignment the day's month then has its month-end adjustment checked again after the
 * commit ({@link SalaryMonthChangedEvent}, payroll redesign step 2b).
 *
 * <p><b>What a correction may change</b> (AS-45): a worked day's check-in and check-out (both), a Piece Rate day's units
 * (left out: the day's approved units are kept), in Manual overtime mode the overtime minutes; or "absent". A
 * face-verified punch never changes (AS-46). The corrected facts pass the checks a first entry of the day passes
 * ({@link ManualEntryRules}, AS-47). A request that changes nothing is refused (AS-48), and so is one made while another
 * request of the day waits for a decision (AS-49).</p>
 *
 * <p><b>One way from facts to pay</b> (AS-44): the preview writes the corrected facts to an unsaved copy of the day
 * ({@link Attendance#unsavedCopy}) and an in-memory list of its decisions, with the same write-back the approval runs
 * on the day itself, and both hand payroll the day built by {@link AttendanceDayCreditor#correctedRequest}. So what the
 * maker and the checker review is exactly what is posted; the fingerprint (AS-56) proves it, as payroll refuses with 409
 * when the amounts changed since the preview.</p>
 *
 * <p><b>Transactions and locks.</b> The submit takes the assignment's day lock first ({@link CreditedDayLock#lockDays},
 * the day may have no row yet: AS-53), then the day's row FOR UPDATE, then writes the request; payroll's own locks come
 * last, inside {@link PayrollCorrectionService#correctDay}. {@link #approveLocked} runs inside the approval's
 * transaction, which already holds the row and the request (row, then approvals, then payroll: no day lock is needed,
 * as an approval inserts no row). Neither reads the trial clock: {@link AttendanceDayCreditor#correctionContextFor}
 * never does, so the READ COMMITTED transaction {@code correctDay} needs is never replaced by a REPEATABLE READ one.</p>
 *
 * <p><b>Refused, in this order</b> (422 unless noted): an admin not signed in; a reason that isn't 1 to 500 characters,
 * negative units or minutes, and on submit a missing or malformed fingerprint (400); an unknown assignment (404); a date
 * that isn't one of its employed days (the manual entry's texts); a day with no credit; a paid leave day; the facts'
 * shape; a first entry's checks (a time still to come and units beyond their limits are 400, as in a manual entry); a
 * face-verified punch changed, or corrected to absent; overtime minutes outside the vacancy's limits (Manual mode);
 * another request of the day waiting; nothing changing; payroll's own refusals of the preview; and on submit the
 * fingerprint of another preview (409).</p>
 *
 * <p><b>Its parts</b> (split out as a pure move, plan §18 BC-10; not beans: the constructor builds them over the beans
 * it already has): {@link CorrectionFactsCheck} reads the day and checks a correction against it,
 * {@link CorrectionWriteBack} writes the corrected facts and the decisions they bring (to the day itself, or to an
 * unsaved copy for a preview), and {@link CorrectionTexts} holds the change summary and the other texts.</p>
 */
@Service
public class AttendanceCorrectionService {

    /**
     * The largest gross change, either way, a maker may self-approve when no other admin can approve (plan §18 AS-55;
     * the spec's fixed figure, MS §11.6).
     */
    public static final BigDecimal SELF_APPROVAL_LIMIT = new BigDecimal("5000.00");

    /** AS-8's text for a preview whose amounts changed before the submit (payroll's approval answers the same). */
    static final String AMOUNTS_CHANGED = "The amounts changed since they were reviewed (the month was released, or "
            + "another change reached this day). Review the correction again.";
    static final String NOT_SIGNED_IN = "Only a signed-in admin can correct attendance.";
    static final String NOT_A_CORRECTION = "Only a correction request has a correction preview.";
    static final String NO_LONGER_WAITING = "This correction is no longer waiting for a decision.";
    static final String ABSENT_CARRIES_NOTHING = "A day marked absent carries no times, units or overtime minutes.";
    static final String BOTH_TIMES = "A worked day needs both the check-in and the check-out.";
    static final String CHECK_OUT_AFTER_CHECK_IN = "The check-out must be after the check-in.";
    static final String UNITS_PIECE_RATE_ONLY = "Units apply only to Piece rate vacancies.";
    static final String AUTO_OVERTIME = "The overtime mode is Auto, so the overtime minutes are worked out from the "
            + "times: leave them out.";
    static final String NO_OVERTIME = "This vacancy doesn't pay overtime; send 0 or leave the minutes out.";
    static final String NOTHING_CHANGES = "These are the day's current facts, so there is nothing to correct.";
    static final String ANOTHER_APPROVER = "Another admin with the approve permission will review it.";
    static final String INVALID_REASON = "reason is required: 1 to 500 characters once spaces at either end are "
            + "removed.";
    static final String INVALID_FINGERPRINT = "fingerprint must be the 64 lower-case hexadecimal characters of the "
            + "preview you reviewed.";

    private static final Pattern FINGERPRINT = Pattern.compile(AttendanceApproval.FINGERPRINT_PATTERN);

    private final AttendanceRepository attendances;
    private final AttendanceApprovalRepository approvalRepository;
    private final AttendanceAdjustmentRepository adjustments;
    private final AttendanceApprovals approvals;
    private final AttendanceApprovalService approvalService;
    private final AttendanceService attendanceService;
    private final AttendanceDayCreditor creditor;
    private final CreditedDayLock creditedDayLock;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final PayrollCorrectionService payrollCorrections;
    /** Announces a corrected Salary month ({@link SalaryMonthChangedEvent}, step 2b) in the approval's transaction. */
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final CorrectionFactsCheck factsCheck;
    private final CorrectionWriteBack writeBack;
    private final CorrectionTexts texts;

    public AttendanceCorrectionService(AttendanceRepository attendances, AttendanceApprovalRepository approvalRepository,
                                       AttendanceAdjustmentRepository adjustments, AttendanceApprovals approvals,
                                       AttendanceApprovalService approvalService, AttendanceService attendanceService,
                                       AttendanceDayCreditor creditor, CreditedDayLock creditedDayLock,
                                       AttendanceSettingService settingService,
                                       VacancyAssignmentLookupService assignmentLookup,
                                       PayrollCorrectionService payrollCorrections, ApplicationEventPublisher events,
                                       Clock clock) {
        this.attendances = attendances;
        this.approvalRepository = approvalRepository;
        this.adjustments = adjustments;
        this.approvals = approvals;
        this.approvalService = approvalService;
        this.attendanceService = attendanceService;
        this.creditor = creditor;
        this.creditedDayLock = creditedDayLock;
        this.assignmentLookup = assignmentLookup;
        this.payrollCorrections = payrollCorrections;
        this.events = events;
        this.clock = clock;
        // Not beans (plan §18 BC-10): built here over the beans this service already has, so its constructor, and
        // every test that builds it, stay as they were.
        this.factsCheck = new CorrectionFactsCheck(settingService, approvals, attendanceService, creditor,
                creditedDayLock, new ManualEntryRules(attendanceService, attendances), clock);
        this.writeBack = new CorrectionWriteBack(approvals, creditor);
        this.texts = new CorrectionTexts(clock);
    }

    // ================================================================================================== the maker

    /**
     * What correcting the day to {@code command} would do, for the maker to review (plan §18 AS-44, AS-55): the day
     * before and after, payroll's preview of the pay difference with its fingerprint, and whether the submit would
     * approve it at once. Writes nothing (a credited Salary week-off with no row is previewed as one, AS-53).
     *
     * @throws BusinessRuleException     for the refusals in the class Javadoc, and payroll's own (passed through)
     * @throws ValidationException       for an invalid reason, negative figures, a time still to come or units beyond
     *                                   their limits
     * @throws ResourceNotFoundException for an unknown assignment
     */
    @Transactional(readOnly = true)
    public CorrectionPreviewView preview(UUID assignmentId, LocalDate date, CorrectionCommand command, UUID adminId) {
        requireSignedIn(adminId);
        Wanted wanted = CorrectionFactsCheck.wanted(command);
        VacancyAssignmentSummary assignment = assignmentLookup.get(assignmentId);
        attendanceService.requireEmployedOn(assignment, date);
        Attendance row = attendances.findByVacancyApplicationIdAndAttendanceDate(assignmentId, date).orElse(null);
        factsCheck.requireCredited(assignmentId, date);
        DayState day = factsCheck.dayState(creditor.correctionContextFor(assignment), date, row);
        Instant now = clock.instant();
        Facts facts = factsCheck.check(day, wanted, true, now);
        Simulation simulation = writeBack.simulate(day, facts, adminId, adminId, now);
        CorrectionPreview preview = payrollCorrections.previewCorrection(simulation.request());
        return view(day, simulation, preview, selfApproval(adminId, preview, row == null ? null : row.getId()));
    }

    /**
     * Submits a correction request (plan §18 AS-44, AS-53, AS-55, AS-56), in one transaction: the day lock, then the
     * day's row FOR UPDATE; a credited Salary week-off with no row first gets the {@code WEEK_OFF} row its paid day off
     * stands for (AS-53: it moves no money and stays if the request is rejected); every refusal is checked again under
     * the locks, and the preview is worked out again and must still have {@code fingerprint} (else 409 with AS-8's
     * text). The request then replaces any pending correction of the day. It is approved at once when the maker may
     * self-approve (no other admin holds the approve permission, the gross change is at most
     * {@link #SELF_APPROVAL_LIMIT}, also with the day's earlier self-approved corrections added, and nothing new becomes
     * payable): the facts are written and payroll posts, still in
     * this transaction ({@link #approveLocked}). Otherwise it waits for a second admin.
     *
     * @return the request as the approvals queue shows it (with what payroll posted, when self-approved)
     * @throws ConflictException when the preview's amounts changed since {@code fingerprint} was worked out
     */
    @Transactional
    public AttendanceApprovalQueueItem submit(UUID assignmentId, LocalDate date, CorrectionCommand command,
                                              String fingerprint, UUID adminId) {
        requireSignedIn(adminId);
        Wanted wanted = CorrectionFactsCheck.wanted(command);
        if (fingerprint == null || !FINGERPRINT.matcher(fingerprint).matches()) {
            throw new ValidationException(INVALID_FINGERPRINT);
        }
        VacancyAssignmentSummary assignment = assignmentLookup.get(assignmentId);
        attendanceService.requireEmployedOn(assignment, date);
        // The global lock order (plan §18 AP-6): the assignment's day lock (the day may have no row yet), then the row.
        creditedDayLock.lockDays(assignmentId);
        Attendance row = attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(assignmentId, date)
                .orElse(null);
        factsCheck.requireCredited(assignmentId, date);
        AssignmentPayContext ctx = creditor.correctionContextFor(assignment);
        if (row == null && ctx.salary() && ctx.dayOff(date)) {
            // AS-53: the row a credited Salary week-off's paid day off stands for, so the request has a day to belong
            // to. A refusal below rolls it back with everything else.
            row = attendances.saveAndFlush(new Attendance(assignmentId, date, AttendanceStatus.WEEK_OFF));
        }
        DayState day = factsCheck.dayState(ctx, date, row);
        Instant now = clock.instant();
        Facts facts = factsCheck.check(day, wanted, true, now);
        Simulation simulation = writeBack.simulate(day, facts, adminId, adminId, now);
        CorrectionPreview preview = payrollCorrections.previewCorrection(simulation.request());
        if (!preview.fingerprint().equals(fingerprint)) {
            throw new ConflictException(AMOUNTS_CHANGED);
        }
        boolean selfApprove = selfApproval(adminId, preview, row == null ? null : row.getId()).willSelfApprove();
        Attendance saved = day.row();
        AttendanceApproval request = AttendanceApproval.correction(saved.getId(), adminId, facts.requested(),
                priorFacts(day), facts.reason(), fingerprint, preview.grossChange(), preview.netChange(), now);
        approvals.open(request, selfApprove);
        // Flushed now: payroll's correction header references the request (FK) when it is self-approved below.
        approvalRepository.saveAndFlush(request);
        if (selfApprove) {
            approveLocked(request, saved, assignment, adminId, fingerprint, true);
        }
        return approvalService.queueItem(request, saved, assignment);
    }

    // ================================================================================================ the checker

    /**
     * A fresh preview of a pending correction request, for the checker to review before approving it (plan §18 AS-44,
     * AS-56): the request's facts worked out against the day as it stands now, with the fingerprint to approve it
     * with. Writes nothing. {@code selfApproval} is {@code (false, null)}: the checker approves it.
     *
     * @throws ResourceNotFoundException when there is no such request
     * @throws BusinessRuleException     for a request other than a correction, one no longer pending, a day that
     *                                   changed so the request no longer applies (another request waiting, say), and
     *                                   payroll's own refusals
     */
    @Transactional(readOnly = true)
    public CorrectionPreviewView previewForChecker(UUID approvalId, UUID adminId) {
        requireSignedIn(adminId);
        AttendanceApproval request = approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance request not found"));
        if (!request.isCorrection()) {
            throw new BusinessRuleException(NOT_A_CORRECTION);
        }
        if (!request.isPending() || !request.isCurrent()) {
            throw new BusinessRuleException(NO_LONGER_WAITING);
        }
        Attendance row = attendances.findById(request.getAttendanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
        VacancyAssignmentSummary assignment = assignmentLookup.get(row.getVacancyApplicationId());
        DayState day = factsCheck.dayState(creditor.correctionContextFor(assignment), row.getAttendanceDate(), row);
        Instant now = clock.instant();
        Facts facts = factsCheck.check(day, CorrectionFactsCheck.stored(request), false, now);
        Simulation simulation = writeBack.simulate(day, facts, request.getRequestedByAdminId(), adminId, now);
        CorrectionPreview preview = payrollCorrections.previewCorrection(simulation.request());
        return view(day, simulation, preview, new SelfApproval(false, null));
    }

    /**
     * Applies a pending correction request: called by {@code AttendanceApprovalService.approveLocked} for a checker
     * ({@code selfApproved} false), and by {@link #submit} for a self-approved request, inside their transaction, holding
     * the row and request locks (plan §18 AS-56, AS-59 to AS-61). Takes no day lock and never reads the trial clock.
     * In this order:
     * <ol>
     *   <li>the shape, face, overtime and waiting checks again, against the request's stored facts (the day may have
     *       changed since the submit);</li>
     *   <li>the facts are written to the day, with the decisions they bring (§5.2: a decided UNITS row, a decided
     *       OVERTIME row in Manual mode, a WEEK_OFF_WORK request on a newly worked week-off in Manual mode);</li>
     *   <li>the corrected request is built from the day as it now stands ({@link AttendanceDayCreditor#correctedRequest}),
     *       so payroll gets exactly what later crediting will read;</li>
     *   <li>the request is marked approved by the checker (a self-approved one already is) and flushed;</li>
     *   <li>payroll posts with {@code fingerprint} ({@link PayrollCorrectionService#correctDay}): a 409 or 422 there
     *       rolls everything back;</li>
     *   <li>one {@code attendance_adjustment} row per changed field (AS-59), by the checker, with the request's
     *       reason;</li>
     *   <li>the day event is sent when the day is final, so new credit types are credited after the commit (AS-33) -
     *       not when payroll left a credit as it was (a forfeited trial day, AS-54);</li>
     *   <li>on a Salary assignment, {@link SalaryMonthChangedEvent} ({@code CORRECTION}) is sent for the day's month,
     *       so the month's month-end adjustment is checked again after the commit (payroll redesign step 2b, R7b): a
     *       settled assignment is never walked again, and the walk may already have checked the month. The listener
     *       does nothing while the month's employed days go on;</li>
     *   <li>the settled mark moves back before the day (P8), and an unexcused absence may end the assignment (AS-52).</li>
     * </ol>
     *
     * @param checkerAdminId the approving admin (the maker, for a self-approved request)
     * @param fingerprint    the fingerprint of the preview the checker (or the self-approving maker) reviewed
     */
    public void approveLocked(AttendanceApproval request, Attendance row, VacancyAssignmentSummary assignment,
                       UUID checkerAdminId, String fingerprint, boolean selfApproved) {
        if (!request.isCorrection() || !request.getAttendanceId().equals(row.getId())) {
            throw new IllegalArgumentException("Approval " + request.getId() + " isn't a correction of attendance "
                    + row.getId());
        }
        Objects.requireNonNull(checkerAdminId, "checkerAdminId");
        Instant now = clock.instant();
        UUID maker = request.getRequestedByAdminId();
        DayState day = factsCheck.dayState(creditor.correctionContextFor(assignment), row.getAttendanceDate(), row);
        Facts facts = factsCheck.check(day, CorrectionFactsCheck.stored(request), false, now);
        CorrectionFacts before = priorFacts(day);

        writeBack.apply(row, facts, maker, checkerAdminId, selfApproved, now);
        attendances.save(row);
        List<AttendanceApproval> after = approvals.current(row.getId());
        PayrollIngestionRequest corrected = creditor.correctedRequest(day.ctx(), row, after);
        if (!selfApproved) {
            request.approve(checkerAdminId, now, null, null);
        }
        approvalRepository.saveAndFlush(request);

        CorrectionFacts afterFacts = correctedFacts(day, row, after);
        CorrectionResult result = payrollCorrections.correctDay(corrected, new CorrectionMeta(request.getId(),
                request.getRequestReason(), maker, selfApproved ? maker : checkerAdminId, selfApproved, fingerprint,
                texts.changeSummary(before, afterFacts)));
        writeAdjustments(row.getId(), before, afterFacts, checkerAdminId, request.getRequestReason());

        if (result.posted() == null || result.posted().notCorrected().isEmpty()) {
            attendanceService.publishIfFinal(row, assignment);
        }
        if (day.ctx().salary()) {
            events.publishEvent(SalaryMonthChangedEvent.of(assignment.vacancyApplicationId(),
                    YearMonth.from(row.getAttendanceDate()), MonthEndAdjustmentTrigger.CORRECTION));
        }
        attendanceService.reopenPayProgress(assignment.vacancyApplicationId(), row.getAttendanceDate());
        if (row.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED) {
            attendanceService.endIfAbsenceStreak(assignment, row.getAttendanceDate());
        }
    }

    // ================================================================================================ the answers

    /**
     * The day's facts before the correction (AS-59): its status and times, the Piece Rate units it pays and the overtime
     * minutes it pays (0 for none; {@code null} for a day not worked or a vacancy without overtime).
     */
    private CorrectionFacts priorFacts(DayState day) {
        Attendance row = day.row();
        boolean worked = row.getStatus() == AttendanceStatus.PRESENT;
        return CorrectionFacts.prior(row.getStatus(), row.getCheckInAt(), row.getCheckOutAt(),
                worked ? paidUnits(day.ctx(), day.current()) : null, paidOvertime(day, row, day.current()));
    }

    /** The day's facts after the write-back, in the same terms as {@link #priorFacts}. */
    private CorrectionFacts correctedFacts(DayState day, Attendance corrected, List<AttendanceApproval> decisions) {
        boolean worked = corrected.getStatus() == AttendanceStatus.PRESENT;
        return new CorrectionFacts(corrected.getStatus(), corrected.getCheckInAt(), corrected.getCheckOutAt(),
                worked ? paidUnits(day.ctx(), decisions) : null, paidOvertime(day, corrected, decisions), !worked);
    }

    private Integer paidOvertime(DayState day, Attendance facts, List<AttendanceApproval> decisions) {
        if (facts.getStatus() != AttendanceStatus.PRESENT || facts.getCheckOutAt() == null
                || !day.assignment().overtimeAllowed()) {
            return null;
        }
        return orZero(creditor.paidOvertimeMinutes(day.assignment(), facts, decisions));
    }

    private CorrectionPreviewView view(DayState day, Simulation simulation, CorrectionPreview preview,
                                       SelfApproval selfApproval) {
        LocalDate date = day.date();
        List<YearMonth> paidInMonths = preview.corrections().stream()
                .map(CorrectionPreview.CreditCorrection::payrollMonth)
                .distinct()
                .sorted()
                .toList();
        return new CorrectionPreviewView(day.assignment().vacancyApplicationId(), date,
                ChronoUnit.DAYS.between(date, LocalDate.now(clock)), priorFacts(day),
                correctedFacts(day, simulation.facts(), simulation.decisions()), preview.corrections(),
                preview.newCreditTypes(), preview.notCorrected(), preview.grossChange(), preview.netChange(),
                preview.fingerprint(), paidInMonths, selfApproval, preview.balanceImpact());
    }

    /**
     * AS-55: the maker self-approves only when no other admin holds the approve permission, the absolute gross change is
     * at most {@link #SELF_APPROVAL_LIMIT}, and nothing new becomes payable (new types are priced only after approval,
     * AS-33, so the change can't be measured before it). When both of the last two fail, the limit is named.
     *
     * <p>The limit also counts the day's earlier self-approved corrections (the 2a-2 review): each correction is
     * measured from what is already posted, so without this a ₹8,000 change could be split into two self-approved
     * ₹4,000 corrections. The day's self-approved changes, this one included, must come to at most the limit either
     * way (summed with their signs, so a maker can still take back a mistake they self-approved).</p>
     *
     * @param attendanceId the day's row, or {@code null} when it has none yet (then it has no earlier correction)
     */
    private SelfApproval selfApproval(UUID maker, CorrectionPreview preview, UUID attendanceId) {
        if (approvals.otherApproverExists(maker)) {
            return new SelfApproval(false, ANOTHER_APPROVER);
        }
        if (preview.grossChange().abs().compareTo(SELF_APPROVAL_LIMIT) > 0) {
            return new SelfApproval(false, "The change in gross pay is " + inr(preview.grossChange()) + ", above "
                    + "₹5,000, so another admin with the approve permission must approve it, and there is none yet: "
                    + "add one.");
        }
        BigDecimal earlier = selfApprovedGrossChange(attendanceId);
        BigDecimal total = earlier.add(preview.grossChange());
        if (total.abs().compareTo(SELF_APPROVAL_LIMIT) > 0) {
            return new SelfApproval(false, "The change in gross pay is " + inr(preview.grossChange()) + ", and with "
                    + "the " + inr(earlier) + " already self-approved on this day the day's self-approved change comes "
                    + "to " + inr(total) + ", above ₹5,000, so another admin with the approve permission must approve "
                    + "it, and there is none yet: add one.");
        }
        if (!preview.newCreditTypes().isEmpty()) {
            return new SelfApproval(false, "The correction makes new pay payable ("
                    + preview.newCreditTypes().stream().map(CorrectionTexts::creditTypeLabel)
                            .collect(Collectors.joining(", "))
                    + "), which is worked out only after approval, so another admin with the approve permission must "
                    + "approve it, and there is none yet: add one.");
        }
        return new SelfApproval(true, null);
    }

    /**
     * The gross change of the day's corrections that were self-approved (AS-55), summed with their signs, as their
     * makers reviewed it ({@code preview_gross_change}, the change that posted: the self-approval runs in the submit's
     * transaction with the fingerprint checked). Read from the day's whole history, as a newer correction supersedes
     * the earlier one. Zero for a day with no row yet.
     */
    private BigDecimal selfApprovedGrossChange(UUID attendanceId) {
        if (attendanceId == null) {
            return BigDecimal.ZERO;
        }
        return approvals.history(attendanceId).stream()
                .filter(a -> a.getSubject() == ApprovalSubject.CORRECTION && a.getStatus() == ApprovalStatus.SELF_APPROVED)
                .map(AttendanceApproval::getPreviewGrossChange)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * AS-59: one {@code attendance_adjustment} row per changed field, as {@code moveForgottenCheckOut} writes them
     * (times as ISO instants), with a missing value written as {@code none} (the new value is NOT NULL). Units and
     * overtime minutes are the ones the day pays, the figures the request's prior facts keep.
     */
    private void writeAdjustments(UUID attendanceId, CorrectionFacts before, CorrectionFacts after, UUID actor,
                                  String reason) {
        List<AttendanceAdjustment> rows = new ArrayList<>();
        if (!Objects.equals(before.checkInAt(), after.checkInAt())) {
            rows.add(new AttendanceAdjustment(attendanceId, "check_in_at", text(before.checkInAt()),
                    text(after.checkInAt()), actor, reason));
        }
        if (!Objects.equals(before.checkOutAt(), after.checkOutAt())) {
            rows.add(new AttendanceAdjustment(attendanceId, "check_out_at", text(before.checkOutAt()),
                    text(after.checkOutAt()), actor, reason));
        }
        if (before.status() != after.status()) {
            rows.add(new AttendanceAdjustment(attendanceId, "status", before.status().name(), after.status().name(),
                    actor, reason));
        }
        if (!sameNumber(before.units(), after.units())) {
            rows.add(new AttendanceAdjustment(attendanceId, "units_completed", numberText(before.units()),
                    numberText(after.units()), actor, reason));
        }
        if (orZero(before.overtimeMinutes()) != orZero(after.overtimeMinutes())) {
            rows.add(new AttendanceAdjustment(attendanceId, "overtime_minutes", text(before.overtimeMinutes()),
                    text(after.overtimeMinutes()), actor, reason));
        }
        adjustments.saveAll(rows);
    }

    // ==================================================================================================== helpers

    private static void requireSignedIn(UUID adminId) {
        if (adminId == null) {
            throw new BusinessRuleException(NOT_SIGNED_IN);
        }
    }
}
