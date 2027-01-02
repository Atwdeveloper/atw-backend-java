package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.Assignment;
import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.CreditRow;
import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.Decision;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalQueueController;
import in.anytimework.atwbackend.attendance.correction.api.admin.AdminAttendanceCorrectionController;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalQueueItemResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.AttendanceCorrectionPreviewResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.PreviewAttendanceCorrectionRequest;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.SubmitAttendanceCorrectionRequest;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationView;
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.application.SalaryMonthChangedEvent;
import in.anytimework.atwbackend.attendance.jobs.application.SweepOutcome;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.credit.application.MonthEndAdjustmentSnapshot;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.NOVEMBER;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCTOBER;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_31;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_6;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.at;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.instant;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The events that check a Salary month's Fixed-mode month-end adjustment again after the payroll walk (payroll redesign
 * step 2b, build spec section 7, T2 part B "events"; rules R7b, R7c, R7d and R8), end to end against the shared local
 * {@code atw_test} database. An approved correction and an Earned Leave draw for a past day publish a
 * {@code SalaryMonthChangedEvent} in their own transaction, and its listener checks the month after the commit; a day
 * credited late by its own day-final event checks its ended month at the end of the day-credit routine. Payroll posts
 * only what differs from what the month's adjustments already posted, into the first month that isn't released, so a
 * resent event posts nothing.
 *
 * <p><b>Fixed 26.</b> Every test runs with Fixed 26 Month days. The Payroll Settings service only schedules future
 * dates and the test months are past, so two ACTIVE {@code MONTH_DAYS} rows are written with SQL before each test,
 * FIXED 26 from 1 Oct 2026 and CALENDAR again from 1 Dec 2026, and deleted after it (the setting is global; test
 * classes run one after another). A Salary day credit saves the Month days in force on its date, so the rows are in
 * place before the walk credits anything.</p>
 *
 * <p><b>The numbers</b> (each worked out separately before it was written here): a salary of 20000.00, October's 31
 * days, Fixed 26. One unpaid absence costs 20000/26 = 769.230769 while its Salary day credit cut only 20000/31 =
 * 645.161290, so the month's adjustment is 20000 x (1/31 - 1/26) = -124.069479, for the whole month (E = 31) and for a
 * window of two or three employed days alike, as long as the month's figure stays above 0. An Earned Leave draw turns
 * the absence into paid leave: the target goes back to 0, so the next adjustment carries +124.069479.</p>
 *
 * <p>The spec's January and February are October and November 2026 here, as in {@link AttendanceCorrectionTestFixture}
 * (the clock is real, so the months must have ended). Every vacancy runs 09:00-18:00 with Sunday off; October 2026
 * begins on a Thursday, so 6 Oct is a Tuesday, 29 Oct a Thursday, 30 Oct a Friday and 31 Oct a Saturday. Each vacancy's
 * end date has passed, so the walk writes the exit marker first and the Salary pay (the adjustments included) starts
 * RELEASED with release kind EXIT. The other half of T2 (the walk, the money states, the safety check) is in its own
 * classes; the exclusions are in {@link MonthEndAdjustmentExclusionsIntegrationTest}.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MonthEndAdjustmentEventsIntegrationTest {

    private static final BigDecimal SALARY = new BigDecimal("20000.00");
    /** 20000 x (1/31 - 1/26): what one unpaid absence adds to an October adjustment in Fixed 26. */
    private static final BigDecimal ONE_ABSENCE = new BigDecimal("-124.069479");
    /** What an Earned Leave draw for that absence posts: the target goes back to 0. */
    private static final BigDecimal ONE_ABSENCE_BACK = new BigDecimal("124.069479");

    private static final LocalDate OCT_1 = OCTOBER.atDay(1);
    private static final LocalDate OCT_29 = LocalDate.of(2026, 10, 29);
    private static final LocalDate OCT_30 = LocalDate.of(2026, 10, 30);
    private static final LocalDate NOV_1 = NOVEMBER.atDay(1);

    /** Fixed 26 from here ... */
    private static final LocalDate FIXED_FROM = OCT_1;
    /** ... and Calendar again from here, so no other month changes. */
    private static final LocalDate CALENDAR_AGAIN = LocalDate.of(2026, 12, 1);
    /**
     * The reason saved on the Month days rows these tests write, shared with
     * {@link MonthEndAdjustmentExclusionsIntegrationTest}: how a row a crashed run left behind is found and deleted.
     */
    private static final String MONTH_DAYS_REASON = "Month-end adjustment events and exclusions integration test "
            + "(payroll redesign step 2b)";

    /** {@code SalaryMonthChangedListener.ID}, stored as each of its publications' {@code listener_id}. */
    private static final String MONTH_CHECK_LISTENER_ID = "attendance.salary-month-changed";

    private static final String DIDNT_COME = "The worker didn't come; a colleague punched in for them.";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private ApplicationEventPublisher events;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private AdminAttendanceCorrectionController corrections;
    @Autowired
    private AdminAttendanceApprovalQueueController queue;
    @Autowired
    private AttendanceApprovalService approvalService;
    @Autowired
    private ManualAttendanceService manualAttendance;
    @Autowired
    private LeaveApplicationService leaveService;
    @Autowired
    private PayrollMonthCloseService monthCloses;

    private AttendanceCorrectionTestFixture fx;
    private final List<UUID> monthDaysRows = new ArrayList<>();

    @BeforeAll
    void createMasterData() {
        fx = new AttendanceCorrectionTestFixture(context);
        fx.createMasterData();
    }

    @BeforeEach
    void putFixedMonthDaysInForce() {
        jdbc.update("DELETE FROM payroll_setting WHERE setting_key = 'MONTH_DAYS' AND reason = ?", MONTH_DAYS_REASON);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payroll_setting WHERE setting_key = 'MONTH_DAYS' "
                        + "AND status = 'ACTIVE' AND effective_from BETWEEN ? AND ?", Integer.class, FIXED_FROM,
                CALENDAR_AGAIN))
                .as("another live MONTH_DAYS row takes effect between %s and %s: delete it before running this test",
                        FIXED_FROM, CALENDAR_AGAIN)
                .isZero();
        monthDaysRows.add(insertMonthDays("FIXED", new BigDecimal("26"), FIXED_FROM));
        monthDaysRows.add(insertMonthDays("CALENDAR", null, CALENDAR_AGAIN));
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            fx.cleanUp();
        } finally {
            deleteMonthDays();
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ================================================================================== a correction (R7b, R8)

    /**
     * R7b: a settled Salary month, worked every working day, has no adjustment (nothing unpaid). A correction of 6 Oct
     * to absent, approved by the checker, takes back the day's Salary day credit and publishes the month's event; after
     * the commit its listener posts one adjustment of -124.069479, dated on the month's last day, in October (still
     * open), with no attendance id, number 1, its snapshot naming the correction as the trigger, the absence, Fixed 26
     * and the salary of the month's latest Salary day credit. The event is the only check a settled month gets: the
     * assignment is never walked again.
     */
    @Test
    void aSettledMonthsDayCorrectedToAbsent_postsTheAdjustmentThroughTheEvent_intoOctoberWhileItIsOpen() {
        Assignment a = salary(OCT_1, OCT_31);
        presentOnEveryWorkingDay(a, OCT_1, OCT_31);
        SweepOutcome outcome = fx.sweep(a);
        assertThat(outcome.settled()).isTrue();
        assertThat(fx.originals(a)).filteredOn(c -> "SALARY_DAY".equals(c.type())).hasSize(31);
        assertThat(adjustments(a)).as("no unpaid absence: the walk's check posts nothing").isEmpty();
        CreditRow tuesday = fx.original(a, OCT_6, "SALARY_DAY");
        CreditRow latestSalaryDay = fx.original(a, OCT_31, "SALARY_DAY");

        AttendanceApprovalQueueItemResponse approved = correctToAbsent(a, OCT_6);

        assertThat(approved.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        fx.awaitPublicationsAttempted(a);
        assertThat(fx.chainGross(a, tuesday)).as("the day's Salary day credit is taken back")
                .isEqualByComparingTo("0");
        AdjustmentRow adjustment = single(adjustments(a));
        assertThat(adjustment.gross()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(adjustment.net()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(adjustment.date()).isEqualTo(OCT_31);
        assertThat(adjustment.payrollMonth()).isEqualTo(OCT_1);
        assertThat(adjustment.status()).isEqualTo("RELEASED");
        assertThat(adjustment.releaseKind()).isEqualTo("EXIT");
        assertThat(adjustment.attendanceId()).isNull();
        assertThat(adjustment.seq()).isEqualTo(1);
        MonthEndAdjustmentSnapshot snapshot = snapshot(adjustment);
        assertThat(snapshot.trigger()).isEqualTo(MonthEndAdjustmentTrigger.CORRECTION.name());
        assertThat(snapshot.workMonth()).isEqualTo(OCTOBER);
        assertThat(snapshot.firstDay()).isEqualTo(OCT_1);
        assertThat(snapshot.lastDay()).isEqualTo(OCT_31);
        assertThat(snapshot.employedDays()).isEqualTo(31);
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(OCT_6);
        assertThat(snapshot.paidLeaveDates()).isEmpty();
        assertThat(snapshot.waitingDates()).isEmpty();
        assertThat(snapshot.fixedDays()).isEqualTo(26);
        assertThat(snapshot.absenceDivisor()).isEqualTo(26);
        assertThat(snapshot.daysInMonth()).isEqualTo(31);
        assertThat(snapshot.salary()).isEqualByComparingTo(SALARY);
        assertThat(snapshot.salarySource()).isEqualTo(MonthEndAdjustmentSnapshot.LATEST_SALARY_DAY);
        assertThat(snapshot.salaryCreditId()).isEqualTo(latestSalaryDay.id());
        assertThat(snapshot.floorApplied()).isFalse();
        assertThat(snapshot.target()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(snapshot.postedBefore()).isEqualByComparingTo("0");
        assertThat(snapshot.difference()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(monthCheckPublications(a, "status = 'COMPLETED'")).as("the correction's one event").isEqualTo(1);
        assertThat(monthCheckPublications(a, "status = 'FAILED'")).isZero();
    }

    /**
     * R7b with R8: once October is released (its earnings closed), a correction of an October day is paid in November,
     * and so is the adjustment its event posts. The adjustment still belongs to October (dated 31 Oct, its snapshot's
     * month), only its payroll month moves on.
     */
    @Test
    void aCorrectionAfterOctoberWasReleased_postsTheAdjustmentIntoNovember() {
        Assignment a = salary(OCT_30, OCT_31);
        fx.present(a, OCT_30, SHIFT_START, SHIFT_END, null);
        fx.present(a, OCT_31, SHIFT_START, SHIFT_END, null);
        assertThat(fx.sweep(a).settled()).isTrue();
        assertThat(adjustments(a)).isEmpty();
        CreditRow friday = fx.original(a, OCT_30, "SALARY_DAY");
        monthCloses.closeEarnings(a.companyId(), OCTOBER, fx.makerId());
        PreviewAttendanceCorrectionRequest body = absentDay();

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_30, body);

        assertThat(preview.paidInMonths()).containsExactly(NOVEMBER);
        assertThat(preview.corrections()).singleElement().satisfies(c -> {
            assertThat(c.originalCreditId()).isEqualTo(friday.id());
            assertThat(c.payrollMonth()).isEqualTo(NOVEMBER);
        });
        UUID requestId = submit(a, OCT_30, body, preview.fingerprint()).approval().id();
        approve(requestId, checkerPreview(requestId).fingerprint());
        fx.awaitPublicationsAttempted(a);

        assertThat(fx.corrections(a)).singleElement()
                .satisfies(c -> assertThat(c.payrollMonth()).isEqualTo(NOV_1));
        AdjustmentRow adjustment = single(adjustments(a));
        assertThat(adjustment.gross()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(adjustment.payrollMonth()).as("October is released: the first later month that isn't")
                .isEqualTo(NOV_1);
        assertThat(adjustment.date()).isEqualTo(OCT_31);
        assertThat(adjustment.status()).isEqualTo("RELEASED");
        assertThat(adjustment.releaseKind()).isEqualTo("EXIT");
        MonthEndAdjustmentSnapshot snapshot = snapshot(adjustment);
        assertThat(snapshot.workMonth()).isEqualTo(OCTOBER);
        assertThat(snapshot.trigger()).isEqualTo(MonthEndAdjustmentTrigger.CORRECTION.name());
        assertThat(snapshot.employedDays()).isEqualTo(2);
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(OCT_30);
        assertThat(monthCheckPublications(a, "status = 'FAILED'")).isZero();
    }

    // =================================================================================== an EL draw (R7c)

    /**
     * R7c: 30 Oct is an excused absence whose leave is still pending, so the walk's check counts it as an unpaid
     * absence and posts -124.069479. Approving the leave afterwards draws the worker's one Earned Leave day for that
     * past day and publishes the month's event; its listener sees paid leave instead, works the target back to 0 and
     * posts the difference, +124.069479, as number 2 with the salary pinned by the first adjustment. The month's
     * adjustments add up to 0.
     */
    @Test
    void anEarnedLeaveDrawForAPastDay_postsThePositiveDifference_bringingTheMonthBackToZero() {
        Assignment a = salary(OCT_29, OCT_31);
        fx.present(a, OCT_29, SHIFT_START, SHIFT_END, null);
        absentExcused(a, OCT_30);
        UUID leaveId = pendingLeave(a, OCT_30);
        earnedLeaveBalance(a, new BigDecimal("1.00"));
        fx.present(a, OCT_31, SHIFT_START, SHIFT_END, null);
        assertThat(fx.sweep(a).settled()).isTrue();
        AdjustmentRow walked = single(adjustments(a));
        assertThat(walked.gross()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(snapshot(walked).trigger()).isEqualTo(MonthEndAdjustmentTrigger.WALK.name());
        assertThat(snapshot(walked).unpaidAbsenceDates()).as("a pending leave is still unpaid").containsExactly(OCT_30);

        LeaveApplicationView decided = leaveService.decide(leaveId, true, fx.checkerId());

        assertThat(decided.elApplied()).isTrue();
        fx.awaitPublicationsAttempted(a);
        List<AdjustmentRow> rows = adjustments(a);
        assertThat(rows).extracting(AdjustmentRow::seq).containsExactly(1, 2);
        assertThat(rows.get(0).id()).isEqualTo(walked.id());
        AdjustmentRow drawn = rows.get(1);
        assertThat(drawn.gross()).isEqualByComparingTo(ONE_ABSENCE_BACK);
        assertThat(drawn.date()).isEqualTo(OCT_31);
        assertThat(drawn.payrollMonth()).isEqualTo(OCT_1);
        assertThat(drawn.attendanceId()).isNull();
        MonthEndAdjustmentSnapshot snapshot = snapshot(drawn);
        assertThat(snapshot.trigger()).isEqualTo(MonthEndAdjustmentTrigger.EL_DRAW.name());
        assertThat(snapshot.paidLeaveDates()).containsExactly(OCT_30);
        assertThat(snapshot.unpaidAbsenceDates()).isEmpty();
        assertThat(snapshot.target()).isEqualByComparingTo("0");
        assertThat(snapshot.postedBefore()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(snapshot.difference()).isEqualByComparingTo(ONE_ABSENCE_BACK);
        assertThat(snapshot.salarySource()).isEqualTo(MonthEndAdjustmentSnapshot.FIRST_ADJUSTMENT);
        assertThat(snapshot.salaryCreditId()).isEqualTo(walked.id());
        assertThat(total(rows)).as("the month's adjustments add up to 0").isEqualByComparingTo("0");
        assertThat(monthCheckPublications(a, "status = 'COMPLETED'")).as("the draw's one event").isEqualTo(1);
        assertThat(monthCheckPublications(a, "status = 'FAILED'")).isZero();
    }

    // ================================================================================= a resent event (R7b)

    /**
     * The listener trusts only the assignment and the month: the same event sent again (twice), after the correction's
     * own event posted -124.069479, finds the target already posted and posts nothing. Every publication is completed,
     * none failed.
     */
    @Test
    void aResentEvent_postsNothingMore() {
        Assignment a = salary(OCT_30, OCT_31);
        fx.present(a, OCT_30, SHIFT_START, SHIFT_END, null);
        fx.present(a, OCT_31, SHIFT_START, SHIFT_END, null);
        assertThat(fx.sweep(a).settled()).isTrue();
        correctToAbsent(a, OCT_30);
        fx.awaitPublicationsAttempted(a);
        AdjustmentRow posted = single(adjustments(a));
        assertThat(posted.gross()).isEqualByComparingTo(ONE_ABSENCE);

        resend(a, OCTOBER, MonthEndAdjustmentTrigger.CORRECTION);
        resend(a, OCTOBER, MonthEndAdjustmentTrigger.CORRECTION);
        fx.awaitPublicationsAttempted(a);

        assertThat(adjustments(a)).extracting(AdjustmentRow::id).containsExactly(posted.id());
        assertThat(monthCheckPublications(a, "status = 'COMPLETED'"))
                .as("the correction's event and the two sent again").isEqualTo(3);
        assertThat(monthCheckPublications(a, "status = 'FAILED'")).isZero();
    }

    // ============================================================================ a day credited late (R7d)

    /**
     * R7d: a two-day window, 30 Oct entered by hand and still waiting for a second admin, 31 Oct an unexcused absence.
     * The walk passes the month's end with no Salary day credit in October, so its check finds nothing to adjust. The
     * checker approves the entry; the day's own event credits it and then checks the ended month, which posts
     * -124.069479 with the day-credited trigger, without any month event. A later walk finds nothing more to post and
     * settles the assignment.
     */
    @Test
    void aDayCreditedLateByItsOwnEvent_checksItsEndedMonth() {
        Assignment a = salary(OCT_30, OCT_31);
        UUID entryId = pendingManualEntry(a, OCT_30);
        fx.absent(a, OCT_31);
        SweepOutcome first = fx.sweep(a);
        assertThat(first.settled()).isFalse();
        assertThat(first.waiting()).isNotNull();
        assertThat(first.waiting().date()).isEqualTo(OCT_30);
        assertThat(first.waiting().reason()).isEqualTo(WaitingReason.APPROVAL_PENDING);
        assertThat(fx.originals(a)).as("no Salary day credit in October yet, so nothing to adjust").isEmpty();

        approvalService.approve(entryId, fx.checkerId(), null, null, null);
        fx.awaitPublicationsAttempted(a);

        CreditRow friday = fx.original(a, OCT_30, "SALARY_DAY");
        AdjustmentRow adjustment = single(adjustments(a));
        assertThat(adjustment.gross()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(adjustment.date()).isEqualTo(OCT_31);
        assertThat(adjustment.payrollMonth()).isEqualTo(OCT_1);
        assertThat(adjustment.seq()).isEqualTo(1);
        MonthEndAdjustmentSnapshot snapshot = snapshot(adjustment);
        assertThat(snapshot.trigger()).isEqualTo(MonthEndAdjustmentTrigger.DAY_CREDITED.name());
        assertThat(snapshot.firstDay()).isEqualTo(OCT_30);
        assertThat(snapshot.lastDay()).isEqualTo(OCT_31);
        assertThat(snapshot.employedDays()).isEqualTo(2);
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(OCT_31);
        assertThat(snapshot.salaryCreditId()).isEqualTo(friday.id());
        assertThat(CreditPublications.failed(jdbc, List.of(a.applicationId()))).isZero();
        assertThat(monthCheckPublications(a, "TRUE")).as("the day's own event checks the month").isZero();

        SweepOutcome second = fx.sweep(a);

        assertThat(second.settled()).isTrue();
        assertThat(adjustments(a)).extracting(AdjustmentRow::id).containsExactly(adjustment.id());
    }

    // =============================================================================================== helpers

    /** One adjustment credit of the assignment, read back with plain SQL; its snapshot as the saved JSON text. */
    private record AdjustmentRow(UUID id, LocalDate date, String status, String releaseKind, LocalDate payrollMonth,
                                 BigDecimal gross, BigDecimal net, int seq, UUID attendanceId, String snapshotJson) {
    }

    /** The assignment's MONTH_END_ADJUSTMENT credits, by their number. */
    private List<AdjustmentRow> adjustments(Assignment a) {
        return jdbc.query("SELECT id, credit_date, status, release_kind, payroll_month, gross_amount, net_amount, "
                        + "adjustment_seq, attendance_id, CAST(settings_snapshot AS text) AS snapshot_json "
                        + "FROM payroll_credit WHERE vacancy_application_id = ? "
                        + "AND credit_type = 'MONTH_END_ADJUSTMENT' ORDER BY adjustment_seq",
                (rs, rowNum) -> new AdjustmentRow(rs.getObject("id", UUID.class),
                        rs.getObject("credit_date", LocalDate.class), rs.getString("status"),
                        rs.getString("release_kind"), rs.getObject("payroll_month", LocalDate.class),
                        rs.getBigDecimal("gross_amount"), rs.getBigDecimal("net_amount"), rs.getInt("adjustment_seq"),
                        rs.getObject("attendance_id", UUID.class), rs.getString("snapshot_json")),
                a.applicationId());
    }

    /** The adjustment's snapshot, read with the application's JSON mapper (as the credit detail reads it). */
    private MonthEndAdjustmentSnapshot snapshot(AdjustmentRow adjustment) {
        return MonthEndAdjustmentSnapshot.fromJson(objectMapper, adjustment.snapshotJson());
    }

    private static AdjustmentRow single(List<AdjustmentRow> rows) {
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private static BigDecimal total(List<AdjustmentRow> rows) {
        return rows.stream().map(AdjustmentRow::gross).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** How many of the month check listener's publications about the assignment match {@code condition}. */
    private int monthCheckPublications(Assignment a, String condition) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE listener_id = ? AND "
                + condition + " AND serialized_event LIKE ?", Integer.class, MONTH_CHECK_LISTENER_ID,
                "%" + a.applicationId() + "%");
        return count == null ? 0 : count;
    }

    /**
     * The month's event sent again, as the outbox would resend it: the same assignment, month and cause, in a
     * transaction of its own, so the listener runs after the commit. A new event id, as every publish has one (the
     * registry tells publications apart by their serialized event); the listener reads only the other fields.
     */
    private void resend(Assignment a, YearMonth month, MonthEndAdjustmentTrigger cause) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> events.publishEvent(
                new SalaryMonthChangedEvent(UUID.randomUUID(), a.applicationId(), month.atDay(1), cause.name())));
    }

    /** A Salary vacancy of 20000.00 a month from {@code start} to {@code end}, for a new worker of a new company. */
    private Assignment salary(LocalDate start, LocalDate end) {
        return fx.assign(fx.newCompany(), VacancyType.SALARY, SALARY, start, end, false);
    }

    /** A whole 09:00-18:00 day on every working day (every day but Sunday) from {@code from} to {@code to}. */
    private void presentOnEveryWorkingDay(Assignment a, LocalDate from, LocalDate to) {
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            if (date.getDayOfWeek() != DayOfWeek.SUNDAY) {
                fx.present(a, date, SHIFT_START, SHIFT_END, null);
            }
        }
    }

    /** An excused absence the close-out recorded (a leave application covers the day). */
    private void absentExcused(Assignment a, LocalDate date) {
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method) "
                + "VALUES (?, ?, ?, 'ABSENT_EXCUSED', 'SYSTEM_DERIVED')", UUID.randomUUID(), a.applicationId(), date);
    }

    /**
     * A leave application for the day, applied the day before and still pending (the API refuses a past date, so it
     * is put in directly). Returns its id.
     */
    private UUID pendingLeave(Assignment a, LocalDate date) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO leave_application (id, vacancy_application_id, leave_date, applied_at, status) "
                + "VALUES (?, ?, ?, ?, 'PENDING')", id, a.applicationId(), date, at(date.minusDays(1), SHIFT_START));
        return id;
    }

    /** The worker's Earned Leave balance at the assignment's company: {@code days} accrued, none used. */
    private void earnedLeaveBalance(Assignment a, BigDecimal days) {
        jdbc.update("INSERT INTO worker_el_balance (id, worker_id, company_id, el_days_accrued, el_days_used) "
                + "VALUES (?, ?, ?, ?, 0)", UUID.randomUUID(), a.workerId(), a.companyId(), days);
    }

    /**
     * A whole 09:00-18:00 day entered by hand by the maker. The shared database always holds other active approvers,
     * so the entry waits for one of them. Returns the id of its MANUAL_ENTRY decision.
     */
    private UUID pendingManualEntry(Assignment a, LocalDate date) {
        manualAttendance.recordManualAttendance(a.applicationId(), date, instant(date, SHIFT_START),
                instant(date, SHIFT_END), fx.makerId());
        UUID dayId = fx.day(a, date).orElseThrow().id();
        Decision entry = fx.currentDecision(dayId, "MANUAL_ENTRY");
        assertThat(entry.status()).as("another admin can approve it, so it waits for them").isEqualTo("PENDING");
        return entry.id();
    }

    /** The maker corrects the day to absent, and the checker approves it with the fingerprint they reviewed. */
    private AttendanceApprovalQueueItemResponse correctToAbsent(Assignment a, LocalDate date) {
        PreviewAttendanceCorrectionRequest body = absentDay();
        UUID requestId = submit(a, date, body, preview(a, date, body).fingerprint()).approval().id();
        return approve(requestId, checkerPreview(requestId).fingerprint());
    }

    private AttendanceCorrectionPreviewResponse preview(Assignment a, LocalDate date,
                                                        PreviewAttendanceCorrectionRequest body) {
        return fx.actingAs(fx.makerId(), () -> corrections.preview(a.applicationId(), date, body).data());
    }

    private AttendanceApprovalQueueItemResponse submit(Assignment a, LocalDate date,
                                                       PreviewAttendanceCorrectionRequest body, String fingerprint) {
        return fx.actingAs(fx.makerId(),
                () -> corrections.submit(a.applicationId(), date, withFingerprint(body, fingerprint)).data());
    }

    private AttendanceCorrectionPreviewResponse checkerPreview(UUID approvalId) {
        return fx.actingAs(fx.checkerId(), () -> corrections.previewForChecker(approvalId).data());
    }

    private AttendanceApprovalQueueItemResponse approve(UUID approvalId, String fingerprint) {
        return fx.actingAs(fx.checkerId(),
                () -> queue.approve(approvalId, new ApproveAttendanceRequest(null, null, null, fingerprint)).data());
    }

    private static PreviewAttendanceCorrectionRequest absentDay() {
        return new PreviewAttendanceCorrectionRequest(null, null, null, null, true, DIDNT_COME);
    }

    private static SubmitAttendanceCorrectionRequest withFingerprint(PreviewAttendanceCorrectionRequest body,
                                                                     String fingerprint) {
        return new SubmitAttendanceCorrectionRequest(body.checkInAt(), body.checkOutAt(), body.unitsCompleted(),
                body.overtimeMinutes(), body.absent(), body.reason(), fingerprint);
    }

    private UUID insertMonthDays(String mode, BigDecimal days, LocalDate effectiveFrom) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO payroll_setting (id, setting_key, value_number, value_text, effective_from, status, "
                        + "reason) VALUES (?, 'MONTH_DAYS', ?, ?, ?, 'ACTIVE', ?)",
                id, new SqlParameterValue(Types.NUMERIC, days), mode, effectiveFrom, MONTH_DAYS_REASON);
        return id;
    }

    private void deleteMonthDays() {
        try {
            for (UUID id : monthDaysRows) {
                jdbc.update("DELETE FROM payroll_setting WHERE id = ?", id);
            }
        } finally {
            monthDaysRows.clear();
        }
    }
}
