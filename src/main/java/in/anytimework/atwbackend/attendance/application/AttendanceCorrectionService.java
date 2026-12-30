package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.AssignmentPayContext;
import in.anytimework.atwbackend.attendance.application.CorrectionPreviewView.SelfApproval;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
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
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
    /** The longest reason a request (and an overtime rejection it writes) keeps, as V84 and V78 store it. */
    private static final int MAX_REASON = 500;
    /**
     * The attendance id a preview hands payroll for a credited Salary week-off that has no row yet (AS-53: only the
     * submit creates it). Payroll's preview doesn't read it, and its fingerprint leaves it out.
     */
    private static final UUID NO_ROW_YET = new UUID(0L, 0L);
    /**
     * The decisions a correction to absent ends: everything about the worked day. Its week-off decision is kept, as a
     * manual entry keeps it (AS-16): were it ended, a later correction back to worked would open a new one, and the
     * week-off work credit it once paid would never be corrected back.
     */
    private static final Set<ApprovalSubject> ENDED_BY_ABSENT =
            EnumSet.complementOf(EnumSet.of(ApprovalSubject.CORRECTION, ApprovalSubject.WEEK_OFF_WORK));
    /** A time of day in the change summary (AS-61), in the business zone: {@code 17:00}. */
    private static final DateTimeFormatter CLOCK_TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final String NONE = "none";

    private final AttendanceRepository attendances;
    private final AttendanceApprovalRepository approvalRepository;
    private final AttendanceAdjustmentRepository adjustments;
    private final AttendanceApprovals approvals;
    private final AttendanceApprovalService approvalService;
    private final AttendanceService attendanceService;
    private final AttendanceDayCreditor creditor;
    private final CreditedDayLock creditedDayLock;
    private final AttendanceSettingService settingService;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final PayrollCorrectionService payrollCorrections;
    /** Announces a corrected Salary month ({@link SalaryMonthChangedEvent}, step 2b) in the approval's transaction. */
    private final ApplicationEventPublisher events;
    private final Clock clock;
    /** A first entry's checks and texts, shared with manual entry (AS-47). */
    private final ManualEntryRules rules;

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
        this.settingService = settingService;
        this.assignmentLookup = assignmentLookup;
        this.payrollCorrections = payrollCorrections;
        this.events = events;
        this.clock = clock;
        this.rules = new ManualEntryRules(attendanceService, attendances);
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
        Wanted wanted = wanted(command);
        VacancyAssignmentSummary assignment = assignmentLookup.get(assignmentId);
        attendanceService.requireEmployedOn(assignment, date);
        Attendance row = attendances.findByVacancyApplicationIdAndAttendanceDate(assignmentId, date).orElse(null);
        requireCredited(assignmentId, date);
        DayState day = dayState(creditor.correctionContextFor(assignment), date, row);
        Instant now = clock.instant();
        Facts facts = check(day, wanted, true, now);
        Simulation simulation = simulate(day, facts, adminId, adminId, now);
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
        Wanted wanted = wanted(command);
        if (fingerprint == null || !FINGERPRINT.matcher(fingerprint).matches()) {
            throw new ValidationException(INVALID_FINGERPRINT);
        }
        VacancyAssignmentSummary assignment = assignmentLookup.get(assignmentId);
        attendanceService.requireEmployedOn(assignment, date);
        // The global lock order (plan §18 AP-6): the assignment's day lock (the day may have no row yet), then the row.
        creditedDayLock.lockDays(assignmentId);
        Attendance row = attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(assignmentId, date)
                .orElse(null);
        requireCredited(assignmentId, date);
        AssignmentPayContext ctx = creditor.correctionContextFor(assignment);
        if (row == null && ctx.salary() && ctx.dayOff(date)) {
            // AS-53: the row a credited Salary week-off's paid day off stands for, so the request has a day to belong
            // to. A refusal below rolls it back with everything else.
            row = attendances.saveAndFlush(new Attendance(assignmentId, date, AttendanceStatus.WEEK_OFF));
        }
        DayState day = dayState(ctx, date, row);
        Instant now = clock.instant();
        Facts facts = check(day, wanted, true, now);
        Simulation simulation = simulate(day, facts, adminId, adminId, now);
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
        DayState day = dayState(creditor.correctionContextFor(assignment), row.getAttendanceDate(), row);
        Instant now = clock.instant();
        Facts facts = check(day, stored(request), false, now);
        Simulation simulation = simulate(day, facts, request.getRequestedByAdminId(), adminId, now);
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
    void approveLocked(AttendanceApproval request, Attendance row, VacancyAssignmentSummary assignment,
                       UUID checkerAdminId, String fingerprint, boolean selfApproved) {
        if (!request.isCorrection() || !request.getAttendanceId().equals(row.getId())) {
            throw new IllegalArgumentException("Approval " + request.getId() + " isn't a correction of attendance "
                    + row.getId());
        }
        Objects.requireNonNull(checkerAdminId, "checkerAdminId");
        Instant now = clock.instant();
        UUID maker = request.getRequestedByAdminId();
        DayState day = dayState(creditor.correctionContextFor(assignment), row.getAttendanceDate(), row);
        Facts facts = check(day, stored(request), false, now);
        CorrectionFacts before = priorFacts(day);

        writeBack(row, row.getId(), facts, new StoredDecisions(row.getId(), now), maker, checkerAdminId, selfApproved,
                now);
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
                changeSummary(before, afterFacts)));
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

    // ============================================================================================ the day and checks

    /**
     * The day a correction is about, as read (under the locks for a submit or an approval).
     *
     * @param row          the day's row; for the preview of a credited Salary week-off with no row, an unsaved
     *                     {@code WEEK_OFF} row standing for it (AS-53)
     * @param attendanceId the row's id ({@link #NO_ROW_YET} for that unsaved row)
     * @param current      the day's current decisions
     */
    private record DayState(VacancyAssignmentSummary assignment, AssignmentPayContext ctx,
                            AttendanceSettingView settings, Attendance row, UUID attendanceId,
                            List<AttendanceApproval> current) {

        LocalDate date() {
            return row.getAttendanceDate();
        }
    }

    private DayState dayState(AssignmentPayContext ctx, LocalDate date, Attendance row) {
        VacancyAssignmentSummary assignment = ctx.assignment();
        AttendanceSettingView settings = settingService.getEffective(assignment.companyId(), date);
        if (row != null) {
            return new DayState(assignment, ctx, settings, row, row.getId(), approvals.current(row.getId()));
        }
        if (ctx.salary() && ctx.dayOff(date)) {
            Attendance unworkedWeekOff = new Attendance(assignment.vacancyApplicationId(), date, AttendanceStatus.WEEK_OFF);
            return new DayState(assignment, ctx, settings, unworkedWeekOff, NO_ROW_YET, List.of());
        }
        // Not reached in practice: only a Salary week-off is credited without a row (a paid day off).
        throw new BusinessRuleException(dateText(date) + " has no attendance record, so there is nothing to correct.");
    }

    /** A correction as asked for: the times to the microsecond (as stored), the reason without its outer spaces. */
    private record Wanted(boolean absent, Instant checkInAt, Instant checkOutAt, BigDecimal units,
                          Integer overtimeMinutes, String reason) {
    }

    /** The maker's command, after the checks Bean Validation makes at the controller (made here too). */
    private static Wanted wanted(CorrectionCommand command) {
        Objects.requireNonNull(command, "command");
        String reason = command.reason() == null ? "" : command.reason().strip();
        if (reason.isEmpty() || reason.length() > MAX_REASON) {
            throw new ValidationException(INVALID_REASON);
        }
        if (command.unitsCompleted() != null && command.unitsCompleted().signum() < 0) {
            throw new ValidationException("unitsCompleted cannot be negative.");
        }
        if (command.overtimeMinutes() != null && command.overtimeMinutes() < 0) {
            throw new ValidationException("overtimeMinutes cannot be negative.");
        }
        return new Wanted(command.absent(), micros(command.checkInAt()), micros(command.checkOutAt()),
                command.unitsCompleted(), command.overtimeMinutes(), reason);
    }

    /** A pending request's stored facts, checked again at the checker's preview and at the approval. */
    private static Wanted stored(AttendanceApproval request) {
        CorrectionFacts facts = request.correctedFacts();
        return new Wanted(facts.absent(), facts.checkInAt(), facts.checkOutAt(), facts.units(),
                facts.overtimeMinutes(), request.getRequestReason());
    }

    /**
     * A correction checked against the day and worked out: what the day becomes.
     *
     * @param status           PRESENT for a worked day; for a day not worked, WEEK_OFF on a week-off date, else an
     *                         absence (excused when leave covers the day, AS-52)
     * @param recordedOvertime the overtime minutes the corrected times record, by the check-out rule (AS-50)
     * @param overtimeManual   whether the company's overtime mode on the date is Manual
     * @param approvedOvertime Manual mode: the overtime minutes the correction approves (left out: 0)
     * @param units            the units as sent; {@code null} keeps the day's approved units
     * @param unitsChange      whether those units differ from the units the day pays now
     * @param opensWeekOffWork whether the correction makes a week-off worked that needs a WEEK_OFF_WORK decision
     *                         (Manual mode and none yet, AS-51)
     */
    private record Facts(boolean absent, AttendanceStatus status, Instant checkInAt, Instant checkOutAt,
                         Integer recordedOvertime, boolean overtimeManual, int approvedOvertime, BigDecimal units,
                         boolean unitsChange, boolean opensWeekOffWork, String reason) {

        /** The facts the request keeps (V84): the times, the units as sent, Manual mode's approved minutes. */
        CorrectionFacts requested() {
            if (absent) {
                return new CorrectionFacts(null, null, null, null, null, true);
            }
            return new CorrectionFacts(null, checkInAt, checkOutAt, units, overtimeManual ? approvedOvertime : null,
                    false);
        }
    }

    /**
     * Checks {@code wanted} against the day, refusals 5 to 11 of the brief in order, and works out what the day
     * becomes. {@code firstSubmit} (the maker's preview and submit) adds a first entry's checks (AS-47) and the
     * nothing-changes refusal (AS-48); the checker's preview and the approval check the stored request again without
     * them (its facts passed them at the submit).
     */
    private Facts check(DayState day, Wanted wanted, boolean firstSubmit, Instant now) {
        Attendance row = day.row();
        LocalDate date = day.date();
        VacancyAssignmentSummary assignment = day.assignment();
        // 5. A paid leave day belongs to the leave flow (AS-45).
        if (row.getStatus() == AttendanceStatus.ON_LEAVE_PAID) {
            throw new BusinessRuleException(dateText(date) + " is a paid leave day; change it through the leave "
                    + "application, not a correction.");
        }

        // 6. The facts' shape (AS-45, AS-50).
        boolean absent = wanted.absent();
        if (absent) {
            if (wanted.checkInAt() != null || wanted.checkOutAt() != null || wanted.units() != null
                    || wanted.overtimeMinutes() != null) {
                throw new BusinessRuleException(ABSENT_CARRIES_NOTHING);
            }
        } else if (wanted.checkInAt() == null || wanted.checkOutAt() == null) {
            throw new BusinessRuleException(BOTH_TIMES);
        }
        // AS-46: a time sent as the app shows the day's own (to the minute) is that time, kept to the second.
        Instant checkIn = absent ? null : keepIfSameMinute(wanted.checkInAt(), row.getCheckInAt());
        Instant checkOut = absent ? null : keepIfSameMinute(wanted.checkOutAt(), row.getCheckOutAt());
        if (!absent && !checkOut.isAfter(checkIn)) {
            throw new BusinessRuleException(CHECK_OUT_AFTER_CHECK_IN);
        }
        if (wanted.units() != null && !day.ctx().pieceRate()) {
            throw new BusinessRuleException(UNITS_PIECE_RATE_ONLY);
        }
        boolean overtimeManual = day.settings().overtimeApprovalMode() == ApprovalMode.MANUAL;
        if (wanted.overtimeMinutes() != null && !overtimeManual) {
            throw new BusinessRuleException(AUTO_OVERTIME);
        }
        if (!absent && day.ctx().pieceRate() && wanted.units() == null
                && !AttendanceApprovals.unitsDecided(day.current())) {
            // A Piece Rate day pays its decided units; one that has none (it was corrected to absent) must be sent them.
            throw new BusinessRuleException("A Piece Rate day needs its units: " + dateText(date)
                    + " has none approved to keep, so send them.");
        }

        // 7. A first entry's checks and texts (AS-47), on the effective times.
        if (firstSubmit && !absent) {
            ManualEntryRules.requireNotInTheFuture(checkIn, checkOut, now);
            rules.requireCheckInBeforeTheEnding(assignment, checkIn);
            rules.requireCheckInAfterTheAcceptance(assignment, checkIn);
            rules.requireCheckInInsideTheWindow(assignment, date, checkIn);
            rules.requireCheckOutWhileTaken(assignment, date, checkOut);
            rules.requireCheckOutByTheEnding(date, checkOut, assignment);
            rules.requireWithinForgottenCheckoutLimit(row, checkOut, assignment);
            if (wanted.units() != null) {
                UnitsLimits.require(wanted.units(), "unitsCompleted");
            }
        }

        // 8. Face-verified punches stay (AS-46).
        requireFacePunchesKept(row, absent, checkIn, checkOut, date);

        // 9. Manual mode's overtime minutes (AS-50).
        int approvedOvertime = wanted.overtimeMinutes() == null ? 0 : wanted.overtimeMinutes();
        if (overtimeManual && !absent && approvedOvertime > 0) {
            requireOvertimeWithinLimits(assignment, date, checkIn, checkOut, approvedOvertime);
        }

        // 10. No other request of the day waiting (AS-49): a correction posted while overtime waits could pay twice.
        List<AttendanceApproval> waiting = AttendanceApprovals.pendingOtherThanCorrection(day.current());
        if (!waiting.isEmpty()) {
            throw new BusinessRuleException(dateText(date) + " has " + requestLabel(waiting.getFirst().getSubject())
                    + " request waiting for a decision. Decide it first, then correct the day.");
        }

        BigDecimal paidUnits = paidUnits(day.ctx(), day.current());
        boolean unitsChange = !absent && wanted.units() != null
                && (paidUnits == null || wanted.units().compareTo(paidUnits) != 0);
        boolean newlyWorked = !absent && row.getStatus() != AttendanceStatus.PRESENT;
        Facts facts = new Facts(absent, absent ? notWorkedStatus(day) : AttendanceStatus.PRESENT, checkIn, checkOut,
                absent ? null : attendanceService.recordedOvertimeMinutes(checkIn, checkOut, date, assignment),
                overtimeManual, approvedOvertime, wanted.units(), unitsChange,
                newlyWorked && ManualEntryRules.opensWeekOffWork(assignment, date, day.settings(), day.current())
                        && creditor.weekOffWorkNeedsApproval(day.ctx(), date, day.attendanceId(), checkIn),
                wanted.reason());

        // 11. A request that changes nothing (AS-48).
        if (firstSubmit && unchanged(day, facts)) {
            throw new BusinessRuleException(NOTHING_CHANGES);
        }
        return facts;
    }

    /** A day not worked: an unworked week-off on a week-off date (never an absence, AP-3), else an absence (AS-52). */
    private AttendanceStatus notWorkedStatus(DayState day) {
        return day.ctx().dayOff(day.date())
                ? AttendanceStatus.WEEK_OFF
                : attendanceService.absenceStatus(day.assignment().vacancyApplicationId(), day.date());
    }

    /**
     * AS-46: a face-verified check-in or check-out can't change (sent to the minute, it is the same punch), and a day
     * with one can't become absent: the punch proves the worker was there.
     */
    private void requireFacePunchesKept(Attendance row, boolean absent, Instant checkIn, Instant checkOut,
                                        LocalDate date) {
        boolean faceCheckIn = row.getCheckInAt() != null && Boolean.TRUE.equals(row.getCheckInFaceVerified());
        boolean faceCheckOut = row.getCheckOutAt() != null && Boolean.TRUE.equals(row.getCheckOutFaceVerified());
        if (absent) {
            if (faceCheckIn || faceCheckOut) {
                throw new BusinessRuleException(dateText(date) + " has a face-verified punch, which proves the worker "
                        + "was there, so it can't be corrected to absent.");
            }
            return;
        }
        if (faceCheckIn && !checkIn.equals(row.getCheckInAt())) {
            throw new BusinessRuleException("The check-in at " + attendanceService.timeText(row.getCheckInAt())
                    + " was verified by face, so a correction can't change it.");
        }
        if (faceCheckOut && !checkOut.equals(row.getCheckOutAt())) {
            throw new BusinessRuleException("The check-out at " + attendanceService.timeText(row.getCheckOutAt())
                    + " was verified by face, so a correction can't change it.");
        }
    }

    /**
     * AS-50, Manual mode: minutes above 0 need a vacancy that pays overtime (checked first: its other limits mean
     * nothing without it), then at most the time from the shift end to the check-out, and at least the "starts after"
     * minimum. Within them, the minutes are at most what the corrected times record, as V78's OVERTIME CHECK needs.
     */
    private void requireOvertimeWithinLimits(VacancyAssignmentSummary assignment, LocalDate date, Instant checkIn,
                                             Instant checkOut, int minutes) {
        OptionalInt minimum = attendanceService.minimumOvertimeMinutes(assignment, date);
        if (!assignment.overtimeAllowed() || minimum.isEmpty()) {
            throw new BusinessRuleException(NO_OVERTIME);
        }
        long afterShiftEnd = AttendanceService.minutesAfterShiftEnd(checkIn, checkOut, date, assignment,
                clock.getZone());
        if (minutes > afterShiftEnd) {
            throw new BusinessRuleException("The overtime can be at most " + afterShiftEnd + " minutes: the time from "
                    + "the shift end to the check-out.");
        }
        if (minutes < minimum.getAsInt()) {
            throw new BusinessRuleException("Overtime counts only from " + minimum.getAsInt() + " minutes after the "
                    + "shift end; send 0 for none.");
        }
    }

    /**
     * AS-48: whether the correction leaves the day as it is - both not worked, or both worked with the same times to
     * the minute, the same paid units and (Manual mode) the same paid overtime minutes.
     */
    private boolean unchanged(DayState day, Facts facts) {
        Attendance row = day.row();
        boolean workedNow = row.getStatus() == AttendanceStatus.PRESENT;
        if (facts.absent() || !workedNow) {
            return facts.absent() && !workedNow;
        }
        if (!ManualEntryRules.sameMinute(facts.checkInAt(), row.getCheckInAt())
                || !ManualEntryRules.sameMinute(facts.checkOutAt(), row.getCheckOutAt()) || facts.unitsChange()) {
            return false;
        }
        return !facts.overtimeManual()
                || facts.approvedOvertime() == orZero(creditor.paidOvertimeMinutes(day.assignment(), row, day.current()));
    }

    private void requireCredited(UUID assignmentId, LocalDate date) {
        if (!creditedDayLock.isCredited(assignmentId, date)) {
            throw new BusinessRuleException(dateText(date) + " has no credit for this assignment, so there is nothing "
                    + "to correct: enter the day normally.");
        }
    }

    private static void requireSignedIn(UUID adminId) {
        if (adminId == null) {
            throw new BusinessRuleException(NOT_SIGNED_IN);
        }
    }

    // ================================================================================================= write-back

    /** Where the write-back's decisions go: the day's own (the approval) or an in-memory list (a preview). */
    private interface Decisions {

        /** The day's current decisions, as the write-back has left them so far. */
        List<AttendanceApproval> current();

        /** Ends the day's current decisions of these subjects (a pending one is cancelled). */
        void supersede(Collection<ApprovalSubject> subjects);

        /** Adds a decision, ending the day's current one of its subject. */
        void open(AttendanceApproval decision);
    }

    /** The day's own decisions, written (the approval). */
    private final class StoredDecisions implements Decisions {

        private final UUID attendanceId;
        private final Instant now;

        StoredDecisions(UUID attendanceId, Instant now) {
            this.attendanceId = attendanceId;
            this.now = now;
        }

        @Override
        public List<AttendanceApproval> current() {
            return approvals.current(attendanceId);
        }

        @Override
        public void supersede(Collection<ApprovalSubject> subjects) {
            approvals.supersede(attendanceId, subjects, now);
        }

        @Override
        public void open(AttendanceApproval decision) {
            approvals.open(decision, false); // decided already: open only replaces the current one and saves it
        }
    }

    /**
     * The day's decisions in memory (a preview): never the managed entities changed, so a preview writes nothing, even
     * inside the submit's read-write transaction.
     */
    private static final class SimulatedDecisions implements Decisions {

        private final List<AttendanceApproval> decisions;

        SimulatedDecisions(List<AttendanceApproval> current) {
            this.decisions = new ArrayList<>(current);
        }

        @Override
        public List<AttendanceApproval> current() {
            return List.copyOf(decisions);
        }

        @Override
        public void supersede(Collection<ApprovalSubject> subjects) {
            decisions.removeIf(d -> subjects.contains(d.getSubject()));
        }

        @Override
        public void open(AttendanceApproval decision) {
            decisions.removeIf(d -> d.getSubject() == decision.getSubject());
            decisions.add(decision);
        }
    }

    /** The day after a preview's write-back: the unsaved copy, its decisions, and the request payroll is handed. */
    private record Simulation(Attendance facts, List<AttendanceApproval> decisions, PayrollIngestionRequest request) {
    }

    /**
     * The preview's write-back (AS-44): the same {@link #writeBack} the approval runs, on an unsaved copy of the day and
     * an in-memory list of its decisions, and the request built from them exactly as the approval builds it.
     */
    private Simulation simulate(DayState day, Facts facts, UUID maker, UUID decider, Instant now) {
        Attendance copy = day.row().unsavedCopy();
        SimulatedDecisions decisions = new SimulatedDecisions(day.current());
        writeBack(copy, day.attendanceId(), facts, decisions, maker, decider, false, now);
        List<AttendanceApproval> after = decisions.current();
        return new Simulation(copy, after, creditor.correctedRequest(day.ctx(), day.attendanceId(), copy, after));
    }

    /**
     * Writes the corrected facts to {@code target} and the decisions they bring to {@code decisions} (§5.2), the one
     * write-back of a preview and an approval:
     * <ul>
     *   <li>absent: the day becomes {@code facts.status()} without times, overtime or units
     *       ({@link Attendance#correctToAbsent}), and its decisions about the worked day end (AS-52);</li>
     *   <li>worked: the times, status and recorded overtime ({@link Attendance#applyCorrection}, a changed time marked
     *       as entered by hand by the maker, AS-60); changed Piece Rate units get a decided UNITS row; in Manual
     *       overtime mode a decided OVERTIME row carries the approved minutes, while in Auto mode (or when the times
     *       record none) the day's overtime decision ends, so the recorded minutes are paid as for any check-out
     *       (AS-50); a newly worked week-off in Manual week-off mode gets a WEEK_OFF_WORK request, self-approved by
     *       the rule a manual entry uses (AS-51).</li>
     * </ul>
     * The decided rows are made by the maker and decided by {@code decider}: APPROVED, or SELF_APPROVED (decided by the
     * maker) when the correction is self-approved.
     */
    private void writeBack(Attendance target, UUID attendanceId, Facts facts, Decisions decisions, UUID maker,
                           UUID decider, boolean selfApproved, Instant now) {
        if (facts.absent()) {
            target.correctToAbsent(facts.status());
            decisions.supersede(ENDED_BY_ABSENT);
            return;
        }
        target.applyCorrection(facts.checkInAt(), facts.checkOutAt(), facts.recordedOvertime(),
                facts.unitsChange() ? facts.units() : null, maker != null ? maker : decider, AttendanceStatus.PRESENT);
        if (facts.unitsChange()) {
            AttendanceApproval units = AttendanceApproval.units(attendanceId, facts.units(), maker, now);
            if (selfApproved) {
                units.selfApprove(now);
            } else {
                units.approve(decider, now, null, facts.units());
            }
            decisions.open(units);
        }
        if (facts.overtimeManual() && facts.recordedOvertime() != null && facts.recordedOvertime() > 0) {
            decideOvertime(attendanceId, facts, decisions, maker, decider, selfApproved, now);
        } else {
            decisions.supersede(EnumSet.of(ApprovalSubject.OVERTIME));
        }
        if (facts.opensWeekOffWork()) {
            AttendanceApproval weekOffWork = AttendanceApproval.request(attendanceId, ApprovalSubject.WEEK_OFF_WORK,
                    maker, now);
            if (maker != null && !approvals.otherApproverExists(maker)) {
                weekOffWork.selfApprove(now);
            }
            decisions.open(weekOffWork);
        }
    }

    /**
     * Manual overtime mode, the corrected times recording overtime (more than 0 minutes; with none, the day's OVERTIME
     * decision is simply ended) (AS-50): a decided OVERTIME row for those recorded
     * minutes - approved for the correction's minutes when above 0, rejected ("Corrected to no overtime: ...") when 0.
     * The day's current decision is kept when it already says exactly that.
     */
    private void decideOvertime(UUID attendanceId, Facts facts, Decisions decisions, UUID maker, UUID decider,
                                boolean selfApproved, Instant now) {
        int recorded = facts.recordedOvertime();
        int approved = facts.approvedOvertime();
        Optional<AttendanceApproval> existing =
                AttendanceApprovals.currentOf(decisions.current(), ApprovalSubject.OVERTIME);
        AttendanceApproval overtime;
        if (approved > 0) {
            if (existing.filter(d -> d.getStatus().approved() && Objects.equals(d.getRequestedMinutes(), recorded)
                    && Objects.equals(d.getApprovedMinutes(), approved)).isPresent()) {
                return;
            }
            overtime = AttendanceApproval.overtime(attendanceId, recorded, maker, now);
            if (selfApproved) {
                // A self-approved correction's rows are SELF_APPROVED (AS-55), with fewer minutes than recorded too.
                overtime.selfApprove(now, approved, null);
            } else {
                overtime.approve(decider, now, approved, null);
            }
        } else {
            if (existing.filter(d -> d.getStatus() == ApprovalStatus.REJECTED
                    && Objects.equals(d.getRequestedMinutes(), recorded)).isPresent()) {
                return;
            }
            overtime = AttendanceApproval.overtime(attendanceId, recorded, maker, now);
            overtime.reject(decider, now, cut("Corrected to no overtime: " + facts.reason()));
        }
        decisions.open(overtime);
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

    private static BigDecimal paidUnits(AssignmentPayContext ctx, List<AttendanceApproval> decisions) {
        return ctx.pieceRate() && AttendanceApprovals.unitsDecided(decisions)
                ? AttendanceApprovals.paidUnits(decisions)
                : null;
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
                    + preview.newCreditTypes().stream().map(AttendanceCorrectionService::creditTypeLabel)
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
     * AS-61: a short text of what changed, for payroll's header, the pay slip and the corrections list; times in the
     * business zone (IST). For example "Check-out 17:00 → 18:00; overtime 0 → 60 min", "Marked absent (was
     * 09:00–17:00)" or "Units 40 → 44".
     */
    private String changeSummary(CorrectionFacts before, CorrectionFacts after) {
        boolean workedBefore = before.status() == AttendanceStatus.PRESENT;
        boolean workedAfter = after.status() == AttendanceStatus.PRESENT;
        List<String> parts = new ArrayList<>();
        if (workedBefore && workedAfter) {
            if (!Objects.equals(before.checkInAt(), after.checkInAt())) {
                parts.add("check-in " + clockTime(before.checkInAt()) + " → " + clockTime(after.checkInAt()));
            }
            if (!Objects.equals(before.checkOutAt(), after.checkOutAt())) {
                parts.add("check-out " + clockTime(before.checkOutAt()) + " → " + clockTime(after.checkOutAt()));
            }
        } else if (workedBefore) {
            parts.add((after.status() == AttendanceStatus.WEEK_OFF ? "marked as an unworked week-off" : "marked absent")
                    + " (was " + span(before) + ")");
        } else if (workedAfter) {
            parts.add("worked " + span(after) + " (was "
                    + (before.status() == AttendanceStatus.WEEK_OFF ? "an unworked week-off" : "absent") + ")");
        }
        if (workedAfter) {
            BigDecimal unitsBefore = workedBefore ? before.units() : null;
            if (after.units() != null && !sameNumber(unitsBefore, after.units())) {
                parts.add(unitsBefore == null ? "units " + numberText(after.units())
                        : "units " + numberText(unitsBefore) + " → " + numberText(after.units()));
            }
            int overtimeBefore = workedBefore ? orZero(before.overtimeMinutes()) : 0;
            int overtimeAfter = orZero(after.overtimeMinutes());
            if (overtimeBefore != overtimeAfter) {
                parts.add(workedBefore ? "overtime " + overtimeBefore + " → " + overtimeAfter + " min"
                        : "overtime " + overtimeAfter + " min");
            }
        }
        if (parts.isEmpty()) {
            return "Facts unchanged";
        }
        String text = String.join("; ", parts);
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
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

    /** AS-49's label of a waiting request, with its article: "an overtime", "a week-off work"... */
    private static String requestLabel(ApprovalSubject subject) {
        return switch (subject) {
            case MANUAL_ENTRY -> "a manual entry";
            case FORGOTTEN_CHECKOUT -> "a forgotten check-out";
            case LATE_ARRIVAL -> "a late arrival";
            case NORMAL_DAY -> "a normal day";
            case OVERTIME -> "an overtime";
            case WEEK_OFF_WORK -> "a week-off work";
            case UNITS -> "a units";
            case CORRECTION -> "a correction";
        };
    }

    /** A payroll credit type in words, as payroll names them in its own texts. */
    private static String creditTypeLabel(String creditType) {
        return switch (creditType) {
            case "DAY" -> "day";
            case "SALARY_DAY" -> "Salary day";
            case "OVERTIME" -> "overtime";
            case "WEEK_OFF_WORK" -> "week-off work";
            case "FESTIVAL_WORK" -> "festival work";
            case "CORRECTION" -> "correction";
            default -> creditType.toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    /**
     * A rupee amount as payroll prints it ({@code PayText.inr}, which attendance may not import: plan §8 module rule):
     * 2 decimals rounded HALF_UP, grouped in lakhs, a negative amount with U+2212, e.g. {@code −₹12,34,567.89}.
     */
    private static String inr(BigDecimal amount) {
        BigDecimal rounded = amount.setScale(2, RoundingMode.HALF_UP);
        String plain = rounded.abs().toPlainString();
        int point = plain.indexOf('.');
        String whole = plain.substring(0, point);
        int lastThree = Math.max(0, whole.length() - 3);
        String rest = whole.substring(0, lastThree);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < rest.length(); i++) {
            if (i > 0 && (rest.length() - i) % 2 == 0) {
                text.append(',');
            }
            text.append(rest.charAt(i));
        }
        if (!rest.isEmpty()) {
            text.append(',');
        }
        text.append(whole, lastThree, whole.length()).append(plain, point, plain.length());
        return (rounded.signum() < 0 ? "−" : "") + "₹" + text;
    }

    private static String dateText(LocalDate date) {
        return AttendanceService.DATE.format(date);
    }

    private String clockTime(Instant instant) {
        return instant == null ? NONE : CLOCK_TIME.format(instant.atZone(clock.getZone()));
    }

    private String span(CorrectionFacts worked) {
        return clockTime(worked.checkInAt()) + "–" + clockTime(worked.checkOutAt());
    }

    private static Instant micros(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }

    private static Instant keepIfSameMinute(Instant sent, Instant onFile) {
        return ManualEntryRules.sameMinute(sent, onFile) ? onFile : sent;
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }

    private static boolean sameNumber(BigDecimal first, BigDecimal second) {
        return first == null ? second == null : second != null && first.compareTo(second) == 0;
    }

    private static String numberText(BigDecimal value) {
        return value == null ? NONE : value.stripTrailingZeros().toPlainString();
    }

    private static String text(Object value) {
        return value == null ? NONE : value.toString();
    }

    private static String cut(String text) {
        return text.length() <= MAX_REASON ? text : text.substring(0, MAX_REASON - 1) + "…";
    }
}
