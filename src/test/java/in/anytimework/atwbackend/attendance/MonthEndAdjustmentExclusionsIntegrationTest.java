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
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.jobs.application.SweepOutcome;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.application.MonthEndAdjustmentSnapshot;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCTOBER;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_31;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_4;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.at;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a month-end adjustment is never taken for (payroll redesign step 2b, build spec section 7, T2 part B
 * "exclusions"; rules R10, R11 and the month-net rule AS-62), end to end against the shared local {@code atw_test}
 * database. An adjustment is a line of the month dated on its window's last day, never a credit of that day: the
 * credited-day lock, a correction of that day (with its reproduce guard), the walk's "already credited" check for a
 * waiting Salary week-off, and the per-credit NEGATIVE_NET anomaly all leave it out. Only the month's net counts it, so
 * a month whose adjustment takes back more than the month still pays opens a MONTH_NET_NEGATIVE.
 *
 * <p><b>Fixed 26.</b> Every test runs with Fixed 26 Month days, written with SQL before each test as two ACTIVE
 * {@code MONTH_DAYS} rows (FIXED 26 from 1 Oct 2026, CALENDAR again from 1 Dec 2026) and deleted after it, exactly as
 * in {@link MonthEndAdjustmentEventsIntegrationTest}, which shares their reason.</p>
 *
 * <p><b>The numbers</b> (each worked out separately before it was written here): a salary of 20000.00, October's 31
 * days, Fixed 26. One unpaid absence makes the month's adjustment 20000 x (1/31 - 1/26) = -124.069479 for a window of
 * three or four employed days as for the whole month, and two make it -248.138958, as long as the month's figure stays
 * above 0. A month of 26 unpaid absences works out to 0 - 20000 x 5/31 = -3225.806452, more than its five Salary days
 * paid when one of them is a part day, so the floor takes back exactly what they paid to the wallet.</p>
 *
 * <p>The spec's January is October 2026 here, as in {@link AttendanceCorrectionTestFixture}. Every vacancy runs
 * 09:00-18:00 with Sunday off; October 2026 begins on a Thursday, so 22 Oct is a Thursday, 25 Oct a Sunday and 31 Oct a
 * Saturday (not a week-off): a Salary week-off on the last day of a window is a vacancy ending on a Sunday.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MonthEndAdjustmentExclusionsIntegrationTest {

    private static final BigDecimal SALARY = new BigDecimal("20000.00");
    /** 20000 x (1/31 - 1/26): what one unpaid absence adds to an October adjustment in Fixed 26. */
    private static final BigDecimal ONE_ABSENCE = new BigDecimal("-124.069479");
    /** The same for two unpaid absences. */
    private static final BigDecimal TWO_ABSENCES = new BigDecimal("-248.138958");
    /** 20000 x 31/31 - 26 x 20000/26 = 0, less the credits' 20000 x 5/31: the formula of a month of 26 absences. */
    private static final BigDecimal TWENTY_SIX_ABSENCES_FORMULA = new BigDecimal("-3225.806452");
    private static final LocalTime ONE_PM = LocalTime.of(13, 0);

    private static final LocalDate OCT_1 = OCTOBER.atDay(1);
    private static final LocalDate OCT_11 = LocalDate.of(2026, 10, 11);
    private static final LocalDate OCT_18 = LocalDate.of(2026, 10, 18);
    private static final LocalDate OCT_22 = LocalDate.of(2026, 10, 22);
    private static final LocalDate OCT_23 = LocalDate.of(2026, 10, 23);
    private static final LocalDate OCT_24 = LocalDate.of(2026, 10, 24);
    private static final LocalDate OCT_25 = LocalDate.of(2026, 10, 25);
    private static final LocalDate OCT_29 = LocalDate.of(2026, 10, 29);
    private static final LocalDate OCT_30 = LocalDate.of(2026, 10, 30);

    /** Fixed 26 from here ... */
    private static final LocalDate FIXED_FROM = OCT_1;
    /** ... and Calendar again from here, so no other month changes. */
    private static final LocalDate CALENDAR_AGAIN = LocalDate.of(2026, 12, 1);
    /** The reason saved on the Month days rows, the same as {@link MonthEndAdjustmentEventsIntegrationTest}'s. */
    private static final String MONTH_DAYS_REASON = "Month-end adjustment events and exclusions integration test "
            + "(payroll redesign step 2b)";

    private static final String DIDNT_COME = "The worker didn't come; a colleague punched in for them.";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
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
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private WorkerDeductionRepository deductions;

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

    // ===================================================================================== the credited-day lock

    /**
     * R11: 31 Oct is entered by hand and waits for a second admin when the walk passes the month's end, so the month's
     * adjustment (-124.069479, for the absence of 30 Oct) is dated on a day with no credit of its own. Payroll's
     * "credited" answers leave it out: the day isn't credited, and the month's credited dates are 29 Oct alone. So the
     * day can't be corrected (a day with no credit is entered normally), and the credited-day lock lets the checker
     * approve the entry (it would refuse a credited day); the day's event credits it, and its month check finds
     * nothing more to post.
     */
    @Test
    void theCreditedDayLockIgnoresAnAdjustmentDatedOnADay_soItsPendingEntryCanStillBeApproved() {
        Assignment a = salary(OCT_29, OCT_31);
        fx.present(a, OCT_29, SHIFT_START, SHIFT_END, null);
        fx.absent(a, OCT_30);
        UUID entryId = pendingManualEntry(a, OCT_31);
        SweepOutcome outcome = fx.sweep(a);
        assertThat(outcome.settled()).isFalse();
        assertThat(outcome.waiting()).isNotNull();
        assertThat(outcome.waiting().date()).isEqualTo(OCT_31);
        assertThat(outcome.waiting().reason()).isEqualTo(WaitingReason.APPROVAL_PENDING);
        AdjustmentRow adjustment = single(adjustments(a));
        assertThat(adjustment.gross()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(adjustment.date()).isEqualTo(OCT_31);
        assertThat(fx.originals(a)).filteredOn(c -> c.date().equals(OCT_31)).extracting(CreditRow::type)
                .as("the adjustment is the only credit dated 31 Oct").containsExactly("MONTH_END_ADJUSTMENT");

        assertThat(ingestion.hasCreditOn(a.applicationId(), OCT_31)).as("an adjustment credits no day").isFalse();
        assertThat(ingestion.creditedDates(List.of(a.applicationId()), OCT_1, OCT_31).get(a.applicationId()))
                .containsExactly(OCT_29);
        assertThatThrownBy(() -> preview(a, OCT_31, absentDay()))
                .as("the adjustment doesn't make the day correctable")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("31 Oct 2026 has no credit for this assignment, so there is nothing to correct: enter the "
                        + "day normally.");

        approvalService.approve(entryId, fx.checkerId(), null, null, null);

        assertThat(fx.decision(entryId).status()).isEqualTo("APPROVED");
        fx.awaitPublicationsAttempted(a);
        fx.original(a, OCT_31, "SALARY_DAY");
        assertThat(ingestion.hasCreditOn(a.applicationId(), OCT_31)).isTrue();
        assertThat(ingestion.creditedDates(List.of(a.applicationId()), OCT_1, OCT_31).get(a.applicationId()))
                .containsExactlyInAnyOrder(OCT_29, OCT_31);
        assertThat(adjustments(a)).as("the day's month check finds the target already posted")
                .extracting(AdjustmentRow::id).containsExactly(adjustment.id());
        assertThat(CreditPublications.failed(jdbc, List.of(a.applicationId()))).isZero();
    }

    // ================================================================= a correction of the adjustment's date

    /**
     * R11: 31 Oct carries both its Salary day credit and the month's adjustment (-124.069479, for the absence of 30
     * Oct). A correction of 31 Oct to absent previews and posts a CORRECTION of the Salary day credit alone: the
     * adjustment is no credit of that day, so it is neither corrected nor replayed (the reproduce guard runs over the
     * day's own credits only, and passes). The correction's event then posts the month's difference as the next
     * adjustment: -124.069479 more, -248.138958 in all for the two absences.
     */
    @Test
    void aCorrectionOfTheAdjustmentsDate_correctsOnlyItsSalaryDay_andTheMonthPostsTheDifference() {
        Assignment a = salary(OCT_29, OCT_31);
        fx.present(a, OCT_29, SHIFT_START, SHIFT_END, null);
        fx.absent(a, OCT_30);
        fx.present(a, OCT_31, SHIFT_START, SHIFT_END, null);
        assertThat(fx.sweep(a).settled()).isTrue();
        AdjustmentRow first = single(adjustments(a));
        assertThat(first.date()).isEqualTo(OCT_31);
        assertThat(first.gross()).isEqualByComparingTo(ONE_ABSENCE);
        CreditRow saturday = fx.original(a, OCT_31, "SALARY_DAY");
        PreviewAttendanceCorrectionRequest body = absentDay();

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_31, body);

        assertThat(preview.corrections()).singleElement().satisfies(c -> {
            assertThat(c.originalCreditId()).isEqualTo(saturday.id());
            assertThat(c.creditType()).isEqualTo("SALARY_DAY");
            assertThat(c.payrollMonth()).isEqualTo(OCTOBER);
            assertThat(c.grossChange()).isEqualByComparingTo(saturday.gross().negate());
        });
        assertThat(preview.grossChange()).isEqualByComparingTo(saturday.gross().negate());
        assertThat(preview.notCorrected()).isEmpty();
        assertThat(preview.newCreditTypes()).isEmpty();
        UUID requestId = submit(a, OCT_31, body, preview.fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(approved.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        fx.awaitPublicationsAttempted(a);
        assertThat(fx.corrections(a)).singleElement()
                .satisfies(c -> assertThat(c.correctsCreditId()).isEqualTo(saturday.id()));
        assertThat(fx.chainGross(a, saturday)).isEqualByComparingTo("0");
        List<AdjustmentRow> rows = adjustments(a);
        assertThat(rows).extracting(AdjustmentRow::seq).containsExactly(1, 2);
        assertThat(rows.get(0).id()).isEqualTo(first.id());
        AdjustmentRow second = rows.get(1);
        assertThat(second.gross()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(second.date()).isEqualTo(OCT_31);
        MonthEndAdjustmentSnapshot snapshot = snapshot(second);
        assertThat(snapshot.trigger()).isEqualTo(MonthEndAdjustmentTrigger.CORRECTION.name());
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(OCT_30, OCT_31);
        assertThat(snapshot.target()).isEqualByComparingTo(TWO_ABSENCES);
        assertThat(snapshot.postedBefore()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(total(rows)).isEqualByComparingTo(TWO_ABSENCES);
    }

    // ======================================================= a Salary week-off that waited on the last day

    /**
     * R11: the vacancy ends on Sunday 25 Oct, so the month's window ends on a week-off. 24 Oct is entered by hand and
     * waits for a second admin, so the walk keeps the Sunday waiting too (it might yet fall after the worker's exit),
     * while its month check posts the adjustment (-124.069479, for the absence of 23 Oct) dated on that Sunday. Once
     * the entry is approved, the next walk pays the Sunday as a paid day off: the adjustment dated on it doesn't make
     * it look credited. The walk then settles the assignment with the one adjustment it already had.
     */
    @Test
    void aSalaryWeekOffThatWaitedOnTheWindowsLastDay_isStillPaid_afterAnAdjustmentWasDatedOnIt() {
        Assignment a = salary(OCT_22, OCT_25);
        fx.present(a, OCT_22, SHIFT_START, SHIFT_END, null);
        fx.absent(a, OCT_23);
        UUID entryId = pendingManualEntry(a, OCT_24);
        SweepOutcome first = fx.sweep(a);
        assertThat(first.settled()).isFalse();
        assertThat(first.waiting()).isNotNull();
        assertThat(first.waiting().date()).isEqualTo(OCT_24);
        AdjustmentRow adjustment = single(adjustments(a));
        assertThat(adjustment.gross()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(adjustment.date()).as("the window's last day, the Sunday").isEqualTo(OCT_25);
        assertThat(snapshot(adjustment).lastDay()).isEqualTo(OCT_25);
        assertThat(snapshot(adjustment).employedDays()).isEqualTo(4);
        assertThat(fx.day(a, OCT_25)).as("a week-off with no row").isEmpty();
        assertThat(fx.originals(a)).filteredOn(c -> c.date().equals(OCT_25)).extracting(CreditRow::type)
                .as("the Sunday waited: only the adjustment is dated on it").containsExactly("MONTH_END_ADJUSTMENT");
        assertThat(ingestion.hasCreditOn(a.applicationId(), OCT_25)).isFalse();

        approvalService.approve(entryId, fx.checkerId(), null, null, null);
        fx.awaitPublicationsAttempted(a);
        fx.original(a, OCT_24, "SALARY_DAY");
        SweepOutcome second = fx.sweep(a);

        assertThat(second.settled()).isTrue();
        CreditRow sunday = fx.original(a, OCT_25, "SALARY_DAY");
        assertThat(sunday.gross()).isPositive();
        assertThat(ingestion.hasCreditOn(a.applicationId(), OCT_25)).isTrue();
        assertThat(adjustments(a)).extracting(AdjustmentRow::id).containsExactly(adjustment.id());
        assertThat(CreditPublications.failed(jdbc, List.of(a.applicationId()))).isZero();
    }

    // ============================================================================ the net checks (R10, AS-62)

    /**
     * R10: an adjustment below zero is meant to be: its net is its gross (no statutory, Benefit fund or deduction), and
     * it never raises the per-credit NEGATIVE_NET. While the month's net stays above zero there is no
     * MONTH_NET_NEGATIVE either.
     */
    @Test
    void aNegativeAdjustment_raisesNoNegativeNet_andAMonthStillAboveZeroRaisesNoMonthNetNegative() {
        Assignment a = salary(OCT_30, OCT_31);
        fx.present(a, OCT_30, SHIFT_START, SHIFT_END, null);
        fx.absent(a, OCT_31);
        assertThat(fx.sweep(a).settled()).isTrue();

        AdjustmentRow adjustment = single(adjustments(a));

        assertThat(adjustment.gross()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(adjustment.net()).isEqualByComparingTo(ONE_ABSENCE);
        assertThat(adjustment.workerStatutory()).isEqualByComparingTo("0");
        assertThat(adjustment.fund()).isEqualByComparingTo("0");
        assertThat(adjustment.deductions()).isEqualByComparingTo("0");
        assertThat(anomaliesOn(adjustment.id())).isEmpty();
        assertThat(anomalies(a.workerId(), "NEGATIVE_NET")).isEmpty();
        assertThat(anomalies(a.workerId(), "MONTH_NET_NEGATIVE")).isEmpty();
        assertThat(payableNet(a, OCT_1)).isPositive();
    }

    /**
     * R10 and AS-62 in a floor month: a 100.00 recurring deduction, 1 Oct worked 09:00-13:00 (a part day, which also
     * takes the deduction), the other 26 working days excused absences without Earned Leave, the four Sundays paid
     * days off. The formula's -3225.806452 would take back more than the month's Salary days paid to the wallet, so the
     * floor makes the adjustment exactly minus what they paid (R6), with no deduction of its own. The month's net goes
     * below zero, so one MONTH_NET_NEGATIVE opens for October naming the adjustment, with the exact details; the
     * adjustment itself never raises NEGATIVE_NET.
     */
    @Test
    void aFloorMonthWithADeduction_opensMonthNetNegativeOnTheAdjustment_neverNegativeNet() {
        Assignment a = salary(OCT_1, OCT_31);
        recurringDeduction(a, new BigDecimal("100.00"));
        fx.present(a, OCT_1, SHIFT_START, ONE_PM, null);
        for (LocalDate date = OCT_1.plusDays(1); !date.isAfter(OCT_31); date = date.plusDays(1)) {
            if (date.getDayOfWeek() != DayOfWeek.SUNDAY) {
                absentExcused(a, date);
                fx.silentlyApprovedLeave(a, date);
            }
        }
        assertThat(fx.sweep(a).settled()).isTrue();
        assertThat(fx.originals(a)).filteredOn(c -> "SALARY_DAY".equals(c.type())).extracting(CreditRow::date)
                .containsExactly(OCT_1, OCT_4, OCT_11, OCT_18, OCT_25);

        BigDecimal paidSalary = paidSalary(a);
        AdjustmentRow adjustment = single(adjustments(a));

        assertThat(fx.insidePayRateOf(fx.original(a, OCT_1, "SALARY_DAY").id())).as("1 Oct is a part day")
                .isLessThan(fx.insidePayRateOf(fx.original(a, OCT_4, "SALARY_DAY").id()));
        assertThat(paidSalary).as("the Salary days paid less than the formula would take back")
                .isLessThan(TWENTY_SIX_ABSENCES_FORMULA.negate());
        assertThat(deductionsTaken(a)).as("the part day took the deduction").isPositive();
        assertThat(adjustment.gross()).isEqualByComparingTo(paidSalary.negate());
        assertThat(adjustment.net()).isEqualByComparingTo(paidSalary.negate());
        assertThat(adjustment.deductions()).isEqualByComparingTo("0");
        MonthEndAdjustmentSnapshot snapshot = snapshot(adjustment);
        assertThat(snapshot.unpaidAbsenceDates()).hasSize(26);
        assertThat(snapshot.paidLeaveDates()).isEmpty();
        assertThat(snapshot.formulaAdjustment()).isEqualByComparingTo(TWENTY_SIX_ABSENCES_FORMULA);
        assertThat(snapshot.floorApplied()).isTrue();
        assertThat(snapshot.paidSalary()).isEqualByComparingTo(paidSalary);
        assertThat(snapshot.target()).isEqualByComparingTo(paidSalary.negate());
        BigDecimal net = payableNet(a, OCT_1);
        assertThat(net).isNegative();
        assertThat(anomalies(a.workerId(), "MONTH_NET_NEGATIVE")).singleElement().satisfies(anomaly -> {
            assertThat(anomaly.creditId()).isEqualTo(adjustment.id());
            assertThat(anomaly.companyId()).isEqualTo(a.companyId());
            assertThat(anomaly.periodMonth()).isEqualTo(OCT_1);
            assertThat(anomaly.resolved()).isFalse();
            assertThat(anomaly.details()).isEqualTo(monthNetDetails("October 2026", net));
        });
        assertThat(anomaliesOn(adjustment.id())).containsExactly("MONTH_NET_NEGATIVE");
        assertThat(anomalies(a.workerId(), "NEGATIVE_NET")).isEmpty();
    }

    // =============================================================================================== helpers

    /** One adjustment credit of the assignment, read back with plain SQL; its snapshot as the saved JSON text. */
    private record AdjustmentRow(UUID id, LocalDate date, BigDecimal gross, BigDecimal net, BigDecimal workerStatutory,
                                 BigDecimal fund, BigDecimal deductions, int seq, String snapshotJson) {
    }

    /** One {@code payroll_anomaly} row of a worker. */
    private record AnomalyRow(UUID companyId, UUID creditId, LocalDate periodMonth, String details, boolean resolved) {
    }

    /** The assignment's MONTH_END_ADJUSTMENT credits, by their number. */
    private List<AdjustmentRow> adjustments(Assignment a) {
        return jdbc.query("SELECT id, credit_date, gross_amount, net_amount, worker_statutory_total, fund_total, "
                        + "total_deductions_applied, adjustment_seq, CAST(settings_snapshot AS text) AS snapshot_json "
                        + "FROM payroll_credit WHERE vacancy_application_id = ? "
                        + "AND credit_type = 'MONTH_END_ADJUSTMENT' ORDER BY adjustment_seq",
                (rs, rowNum) -> new AdjustmentRow(rs.getObject("id", UUID.class),
                        rs.getObject("credit_date", LocalDate.class), rs.getBigDecimal("gross_amount"),
                        rs.getBigDecimal("net_amount"), rs.getBigDecimal("worker_statutory_total"),
                        rs.getBigDecimal("fund_total"), rs.getBigDecimal("total_deductions_applied"),
                        rs.getInt("adjustment_seq"), rs.getString("snapshot_json")),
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

    /**
     * What the assignment's Salary day credits paid to the wallet in their Pay Rate Breakup (R6: what the floor never
     * lets an adjustment take back more than). The tests that read it make no corrections.
     */
    private BigDecimal paidSalary(Assignment a) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(e.amount), 0) FROM payroll_credit_earning e "
                + "JOIN payroll_credit c ON c.id = e.payroll_credit_id WHERE c.vacancy_application_id = ? "
                + "AND c.credit_type = 'SALARY_DAY' AND c.status <> 'FORFEITED' AND e.goes_to = 'WALLET' "
                + "AND e.section = 'PAY_RATE_BREAKUP'", BigDecimal.class, a.applicationId());
    }

    /** The deductions the assignment's credits took. */
    private BigDecimal deductionsTaken(Assignment a) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(total_deductions_applied), 0) FROM payroll_credit "
                + "WHERE vacancy_application_id = ?", BigDecimal.class, a.applicationId());
    }

    /** The worker's payable net of a payroll month, summed as the month-net check sums it. */
    private BigDecimal payableNet(Assignment a, LocalDate payrollMonth) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(net_amount), 0) FROM payroll_credit WHERE worker_id = ? "
                + "AND payroll_month = ? AND status IN ('PENDING', 'RELEASED')", BigDecimal.class, a.workerId(),
                payrollMonth);
    }

    private List<AnomalyRow> anomalies(UUID workerId, String anomalyType) {
        return jdbc.query("SELECT company_id, payroll_credit_id, period_month, details, resolved FROM payroll_anomaly "
                        + "WHERE worker_id = ? AND anomaly_type = ? ORDER BY detected_at, id",
                (rs, rowNum) -> new AnomalyRow(rs.getObject("company_id", UUID.class),
                        rs.getObject("payroll_credit_id", UUID.class), rs.getObject("period_month", LocalDate.class),
                        rs.getString("details"), rs.getBoolean("resolved")),
                workerId, anomalyType);
    }

    /** The anomaly types raised on one credit. */
    private List<String> anomaliesOn(UUID creditId) {
        return jdbc.queryForList("SELECT anomaly_type FROM payroll_anomaly WHERE payroll_credit_id = ? "
                + "ORDER BY anomaly_type", String.class, creditId);
    }

    /** The MONTH_NET_NEGATIVE details for a month whose payable net is {@code net} (below zero). */
    private static String monthNetDetails(String month, BigDecimal net) {
        return "The worker's net pay for " + month + " is " + PayText.inr(net.negate()) + " below zero after this "
                + "credit. It resolves by itself once the month's net is back at zero or more.";
    }

    /**
     * A recurring deduction of {@code amount} on the assignment, of a type that needs no approval, starting the day
     * before 1 Oct so it applies to every October credit that takes deductions. Saved straight through the repository:
     * the service refuses a start before today (plan §18 AX).
     */
    private void recurringDeduction(Assignment a, BigDecimal amount) {
        UUID typeId = jdbc.queryForObject("SELECT id FROM deduction_type WHERE needs_approval = FALSE "
                + "AND status = 'ACTIVE' ORDER BY display_order LIMIT 1", UUID.class);
        UUID id = deductions.save(new WorkerDeduction(a.companyId(), a.workerId(), a.applicationId(), typeId, false,
                amount, true, OCT_1.minusDays(1), null, fx.makerId(), "Month-end adjustment integration test")).getId();
        jdbc.update("UPDATE worker_deduction SET created_at = ? WHERE id = ?",
                at(OCT_1.minusDays(1), LocalTime.MIDNIGHT), id);
    }

    /** A Salary vacancy of 20000.00 a month from {@code start} to {@code end}, for a new worker of a new company. */
    private Assignment salary(LocalDate start, LocalDate end) {
        return fx.assign(fx.newCompany(), VacancyType.SALARY, SALARY, start, end, false);
    }

    /** An excused absence the close-out recorded (a leave application covers the day). */
    private void absentExcused(Assignment a, LocalDate date) {
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method) "
                + "VALUES (?, ?, ?, 'ABSENT_EXCUSED', 'SYSTEM_DERIVED')", UUID.randomUUID(), a.applicationId(), date);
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
