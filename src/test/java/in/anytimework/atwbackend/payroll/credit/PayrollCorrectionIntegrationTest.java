package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview.CreditCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview.EarningChange;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview.StatutoryChange;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CorrectionHeader;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CorrectionRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.EarningLine;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.LineSums;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.StatutoryLine;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.WrittenRows;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.PAID_HOURS;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.sum;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Step 2a-1 end to end on the local {@code atw_test} Postgres (plan §18 AS; TRD TR-PAY-01, spec §0.4, §9.5): correcting
 * a day that is already credited never changes a saved credit. It writes NEW {@code CORRECTION} credits, one per
 * original credit whose amounts change, each worth what the day should pay less what is already posted for it, line by
 * line, and one header per approval.
 *
 * <ul>
 *   <li>The amounts: ARREARS earning lines and CORRECTION statutory lines are the target (the engine re-run on the
 *       original's saved inputs with only the corrected facts changed) less the original and the corrections posted
 *       before; a chain of corrections converges, and correcting back posts the exact negative; an absence reverses
 *       the day in full.</li>
 *   <li>The money state and month (Q1, Q2, AR-3): Daily, Hourly and Piece Rate corrections are RELEASED at once, even
 *       negative ones; Salary ones wait PENDING in the original's month, or in the next month once the original's month
 *       is released, or are RELEASED at the worker's exit; a HELD trial day's correction is HELD and follows the trial
 *       (release, forfeit); a FORFEITED day is never corrected (Q7).</li>
 *   <li>Overtime (Q8) and new credit types: the overtime credit is corrected through the engine down to a full
 *       reversal; a type the day doesn't have yet is listed, never written by the correction.</li>
 *   <li>The Employee PF ceiling (Q12): an increase is cut to the target month's headroom (CORRECTION_LIMITED), a later
 *       decrease first uses up the cut part, and a refund lowers the month's total only to zero, a HELD one released
 *       on its own too. The assignment's HELD lines of the month count against the ceiling with their sign (AP-2), so
 *       a HELD day corrected away and back in a later month posts the exact reverse even at that month's ceiling.</li>
 *   <li>Deductions (Q13): a correction takes none, and warns staff when the corrected day can't carry what the original
 *       took (DEDUCTION_OVER_WALL).</li>
 *   <li>Safety: a repeat of the same approval writes nothing; a fingerprint that doesn't match is refused (409); a
 *       credit the engine can't reproduce from what it saved (a line, or the rate row a statutory line names), or one
 *       whose snapshot names a statutory version that doesn't exist, is refused (422). Each refusal writes nothing.
 *       A day paid under a version a late government notice has since replaced is corrected: that is
 *       {@code LateNoticeFactCorrectionIntegrationTest}.</li>
 * </ul>
 *
 * <p><b>How the expected amounts are found.</b> Never hardcoded: the target comes from the engine through the fixture's
 * preview (the same rules the credit writer reads), and what is posted from the saved lines; every expected line is
 * the difference of the two. That holds because each corrected day here is the worker's first credit of the month, so
 * its saved month totals are zero, exactly what the preview assumes (the PF test, which needs a month near its ceiling,
 * says where it differs).</p>
 *
 * <p>The data comes from {@link CreditTestFixture}: October 2026, a fully past month (31 days; Sundays are the 4th,
 * 11th, 18th and 25th), so nothing depends on the day the suite runs; a test that releases a month uses a company of
 * its own. Days are credited through the real {@code ingestDay}, as attendance hands them over, and corrected through
 * the real {@link PayrollCorrectionService}; each correction is posted under an approved attendance decision the
 * fixture inserts ({@link CreditTestFixture#correctionApproval}). Not {@code @Transactional}: the services commit, and
 * {@link CreditTestFixture#cleanUp()} deletes the test's rows. {@code PayrollCorrectionConcurrencyIntegrationTest} has
 * the tests that need threads (the preview's lock-free read, the month release, two postings at once).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PayrollCorrectionIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    /** A Monday (4 Oct 2026 is a Sunday, the test vacancies' week-off). */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    /** A Saturday: 6 to 10 Oct are five working days in a row. */
    private static final LocalDate OCT_10 = LocalDate.of(2026, 10, 10);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    /** A Monday (1 Nov 2026 is a Sunday): 2 to 7 Nov are six working days in a row. */
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);
    private static final LocalDate NOV_7 = LocalDate.of(2026, 11, 7);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    private static final LocalTime NINE_THIRTY_AM = LocalTime.of(9, 30);
    private static final LocalTime ONE_PM = LocalTime.of(13, 0);
    private static final LocalTime THREE_PM = LocalTime.of(15, 0);
    private static final LocalTime SEVEN_PM = LocalTime.of(19, 0);
    private static final LocalTime EIGHT_PM = LocalTime.of(20, 0);
    private static final LocalTime NINE_PM = LocalTime.of(21, 0);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    /**
     * A Daily rate whose full day takes ₹354 of Employee PF (12% of a ₹2,950 Basic): five such days take ₹1,770 of the
     * ₹1,800 monthly ceiling ({@code LateCreditIntegrationTest} uses the same numbers).
     */
    private static final BigDecimal BIG_DAILY_RATE = new BigDecimal("5900.00");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    /** ₹200 a piece: even 4 pieces (₹800) pay well above the ₹300 minimum daily wage. */
    private static final BigDecimal RATE_PER_PIECE = new BigDecimal("200.00");
    private static final BigDecimal FOUR_PIECES = new BigDecimal("4");
    private static final BigDecimal SIX_PIECES = new BigDecimal("6");
    private static final BigDecimal NINE_PIECES = new BigDecimal("9");
    /** A recurring deduction a whole ₹1,000 day carries easily, and half an hour of it can't. */
    private static final BigDecimal DAILY_DEDUCTION = new BigDecimal("100.00");
    private static final String REASON = "The check-out was entered late";
    /** An unpaid trial whose outcome isn't known yet: the day's credits are saved HELD. */
    private static final Trial UNPAID_TRIAL_UNDECIDED = new Trial(true, false, false);
    /** A well-formed fingerprint (64 lower-case hex digits) that no real correction has. */
    private static final String WRONG_FINGERPRINT = "0".repeat(64);
    private static final Pattern SHA_256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollCorrectionService corrections;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ============================================================================================ the amounts

    /**
     * A Daily day credited 09:00-13:00 whose check-out was really 18:00. The preview (which writes nothing) shows one
     * change; posting it writes one CORRECTION credit for the difference: RELEASED at once like any Daily credit, in
     * October (not released), its ARREARS and CORRECTION statutory lines the whole day less the morning, line by line,
     * on the original's rate rows; it links to the original and to the header, which keeps the reason (trimmed), the
     * maker and the checker and the fingerprint reviewed. The original and its lines are untouched, and October's
     * Employee PF total now holds the whole day's.
     */
    @Test
    void aLaterCheckOut_postsOneCorrectionWorthTheWholeDayLessTheMorning() {
        Assignment a = daily(fx.company(), false, null);
        Credited day = credit(a, OCT_5, ONE_PM);
        CreditRow original = day.only();
        List<EarningLine> originalEarnings = fx.earningLines(original.id());
        List<StatutoryLine> originalStatutory = fx.statutoryLines(original.id());
        PayrollIngestionRequest corrected = correctedTo(a, day, SHIFT_END);
        PayResult wholeDay = dayWorkedTo(a, OCT_5, SHIFT_END);

        WrittenRows beforePreview = fx.writtenRows(a);
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        assertThat(fx.writtenRows(a)).as("a preview writes nothing").isEqualTo(beforePreview);
        assertThat(preview.vacancyApplicationId()).isEqualTo(a.applicationId());
        assertThat(preview.date()).isEqualTo(OCT_5);
        assertThat(preview.newCreditTypes()).isEmpty();
        assertThat(preview.notCorrected()).isEmpty();
        assertThat(preview.fingerprint()).matches(SHA_256_HEX);
        assertThat(preview.corrections()).hasSize(1);
        CreditCorrection change = preview.corrections().get(0);
        assertThat(change.originalCreditId()).isEqualTo(original.id());
        assertThat(change.creditType()).isEqualTo("DAY");
        assertThat(change.payrollMonth()).as("October isn't released").isEqualTo(OCTOBER);
        assertThat(change.status()).as("Daily pay is released at once").isEqualTo("RELEASED");
        assertThat(change.releaseKind()).isEqualTo("AT_ONCE");
        assertThat(change.grossChange()).as("the afternoon adds pay").isPositive();
        assertThat(change.statutory()).as("no ceiling is near").allSatisfy(s ->
                assertThat(s.notDeducted()).isEqualByComparingTo(ZERO));
        assertThat(change.warnings()).isEmpty();
        assertThat(preview.grossChange()).isEqualByComparingTo(change.grossChange());
        assertThat(preview.netChange()).isEqualByComparingTo(change.netChange());

        UUID approval = fx.correctionApproval(day.attendanceId());
        CorrectionResult result = corrections.correctDay(corrected, new CorrectionMeta(approval, "  " + REASON + "  ",
                fx.adminId(), fx.approverId(), false, preview.fingerprint()));

        assertThat(result.alreadyPosted()).isFalse();
        assertThat(result.posted()).isNotNull();
        assertThat(result.posted().fingerprint()).as("posted what was reviewed").isEqualTo(preview.fingerprint());
        List<CorrectionRow> saved = fx.corrections(a.applicationId());
        assertThat(saved).hasSize(1);
        CorrectionRow correction = saved.get(0);
        assertThat(result.correctionCreditIds()).containsExactly(correction.credit().id());
        assertThat(correction.correctsCreditId()).isEqualTo(original.id());
        assertThat(correction.payrollCorrectionId()).isEqualTo(result.payrollCorrectionId());
        CreditRow c = correction.credit();
        assertThat(c.status()).isEqualTo("RELEASED");
        assertThat(c.releaseKind()).isEqualTo("AT_ONCE");
        assertThat(c.releasedAt()).isNotNull();
        assertThat(c.payrollMonth()).isEqualTo(OCT_1);
        assertThat(c.vacancyType()).isEqualTo("DAILY");
        assertThat(c.trial()).isFalse();
        assertThat(c.attendanceId()).isEqualTo(original.attendanceId());
        assertCorrection(correction, change, wholeDay, List.of(original.id()));
        assertThat(fx.statutoryLines(c.id())).as("each statutory line on the original's rate row").allSatisfy(line ->
                assertThat(line.rateId()).isEqualTo(lineOf(originalStatutory, line.componentId()).rateId()));
        Map<LineKey, PayResult.Line> targetLines = wholeDay.lines().stream()
                .collect(Collectors.toMap(l -> new LineKey(l.componentId(), l.extraPayPart()), Function.identity(),
                        (first, second) -> first));
        assertThat(fx.earningLines(c.id())).as("each ARREARS line describes its component as the day's line does")
                .allSatisfy(line -> {
                    PayResult.Line target = targetLines.get(new LineKey(line.componentId(), line.extraPayPart()));
                    assertThat(target).isNotNull();
                    assertThat(line.section()).isEqualTo(target.section().name());
                    assertThat(line.insidePayRate()).isEqualTo(target.insidePayRate());
                    assertThat(line.goesTo()).isEqualTo(target.goesTo().name());
                });

        CorrectionHeader header = fx.correctionHeader(approval).orElseThrow();
        assertThat(header.id()).isEqualTo(result.payrollCorrectionId());
        assertThat(header.source()).isEqualTo("ATTENDANCE");
        assertThat(header.attendanceApprovalId()).isEqualTo(approval);
        assertThat(header.vacancyApplicationId()).isEqualTo(a.applicationId());
        assertThat(header.creditDate()).isEqualTo(OCT_5);
        assertThat(header.reason()).as("kept without the surrounding spaces").isEqualTo(REASON);
        assertThat(header.requestedByAdminId()).as("the maker").isEqualTo(fx.adminId());
        assertThat(header.approvedByAdminId()).as("the checker").isEqualTo(fx.approverId());
        assertThat(header.selfApproved()).isFalse();
        assertThat(header.fingerprint()).isEqualTo(preview.fingerprint());

        assertThat(fx.credit(original.id())).as("a saved credit is never changed").isEqualTo(original);
        assertThat(fx.earningLines(original.id())).isEqualTo(originalEarnings);
        assertThat(fx.statutoryLines(original.id())).isEqualTo(originalStatutory);
        UUID pf = cappedComponent(originalStatutory);
        assertThat(fx.runningTotalAmount(a.workerId(), OCT_1)).as("October's Employee PF now holds the whole day's")
                .isEqualByComparingTo(statutoryOf(wholeDay).get(pf).amount())
                .isEqualByComparingTo(fx.cappedStatutoryTotal(a.workerId(), OCT_1, OCT_31));
        assertThat(fx.anomaliesOn(c.id())).isEmpty();
    }

    /**
     * The same kind of day corrected to an absence: one correction reverses every line and total in full, so the day's
     * chain adds up to zero. It is still RELEASED at once (Q2: recorded as money to recover; no money moves), raises no
     * NEGATIVE_NET (a negative correction is normal) and takes the day's Employee PF off October's total. Posted as a
     * self-approval (no second admin), which the header records.
     */
    @Test
    void aDayCorrectedToAbsent_isReversedInFull_andTheReversalIsReleasedAtOnce() {
        Assignment a = daily(fx.company(), false, null);
        Credited day = credit(a, OCT_5, SHIFT_END);
        CreditRow original = day.only();
        PayrollIngestionRequest absent = absentOn(a, day);

        CorrectionPreview preview = corrections.previewCorrection(absent);
        assertThat(preview.newCreditTypes()).isEmpty();
        assertThat(preview.corrections()).hasSize(1);
        CreditCorrection change = preview.corrections().get(0);
        assertThat(change.status()).as("negative Daily pay is released at once too").isEqualTo("RELEASED");
        assertThat(change.releaseKind()).isEqualTo("AT_ONCE");
        assertThat(change.grossChange()).isEqualByComparingTo(original.gross().negate());
        assertThat(change.netChange()).isEqualByComparingTo(original.net().negate());

        UUID approval = fx.correctionApproval(day.attendanceId());
        CorrectionResult result = corrections.correctDay(absent, new CorrectionMeta(approval,
                "The worker didn't come; the punch was a mistake", fx.adminId(), fx.adminId(), true,
                preview.fingerprint()));

        assertThat(result.alreadyPosted()).isFalse();
        CorrectionRow correction = correctionOf(a, result, original.id());
        assertCorrection(correction, change, null, List.of(original.id()));
        CreditRow c = correction.credit();
        assertThat(c.gross()).isNegative();
        assertThat(c.net()).isNegative();
        assertThat(arrearsOf(c.id())).as("every earning line reversed")
                .isEqualTo(nonZero(negated(postedEarnings(List.of(original.id())))));
        assertThat(correctionStatutoryOf(c.id())).as("every statutory line reversed (a line kept only for its note "
                + "has nothing to reverse)").isEqualTo(nonZeroStatutory(negatedStatutory(
                postedStatutory(List.of(original.id())))));
        List<CreditRow> chain = List.of(fx.credit(original.id()), c);
        for (Function<CreditRow, BigDecimal> column : List.<Function<CreditRow, BigDecimal>>of(CreditRow::gross,
                CreditRow::workerStatutory, CreditRow::companyStatutory, CreditRow::fund, CreditRow::net,
                CreditRow::minWageTopUp)) {
            assertThat(sum(chain, column)).as("the day's chain adds up to zero").isEqualByComparingTo(ZERO);
        }
        assertThat(fx.creditAnomalyCount(a.workerId(), "NEGATIVE_NET")).as("a negative correction is normal").isZero();
        assertThat(fx.runningTotalAmount(a.workerId(), OCT_1)).as("the day's Employee PF is off October's total")
                .isEqualByComparingTo(ZERO);
        CorrectionHeader header = fx.correctionHeader(approval).orElseThrow();
        assertThat(header.selfApproved()).isTrue();
        assertThat(header.requestedByAdminId()).isEqualTo(fx.adminId());
        assertThat(header.approvedByAdminId()).isEqualTo(fx.adminId());
    }

    /**
     * Two corrections in a row converge: 09:00-13:00 corrected to 15:00 posts the two hours, then corrected to 18:00
     * posts only what is still missing, and the chain then holds exactly the whole day, line by line.
     */
    @Test
    void twoCorrectionsInARow_converge_theSecondPostingOnlyWhatIsStillMissing() {
        Assignment a = daily(fx.company(), false, null);
        Credited day = credit(a, OCT_5, ONE_PM);
        CreditRow original = day.only();
        PayResult toThreePm = dayWorkedTo(a, OCT_5, THREE_PM);
        PayResult wholeDay = dayWorkedTo(a, OCT_5, SHIFT_END);

        CorrectionResult first = post(correctedTo(a, day, THREE_PM));
        CorrectionRow c1 = correctionOf(a, first, original.id());
        assertCorrection(c1, changeTo(first, original.id()), toThreePm, List.of(original.id()));

        CorrectionResult second = post(correctedTo(a, day, SHIFT_END));
        CorrectionRow c2 = correctionOf(a, second, original.id());
        assertCorrection(c2, changeTo(second, original.id()), wholeDay, List.of(original.id(), c1.credit().id()));
        assertThat(c2.credit().gross()).as("only the rest of the afternoon")
                .isEqualByComparingTo(LineSums.of(wholeDay).gross().subtract(LineSums.of(toThreePm).gross()));

        List<UUID> chain = List.of(original.id(), c1.credit().id(), c2.credit().id());
        assertThat(nonZero(postedEarnings(chain))).as("the chain holds the whole day's earning lines")
                .isEqualTo(nonZero(earningsOf(wholeDay)));
        assertThat(nonZeroStatutory(postedStatutory(chain))).as("and its statutory lines")
                .isEqualTo(nonZeroStatutory(statutoryOf(wholeDay)));
        List<CreditRow> rows = chain.stream().map(fx::credit).toList();
        assertThat(sum(rows, CreditRow::gross)).isEqualByComparingTo(LineSums.of(wholeDay).gross());
        assertThat(sum(rows, CreditRow::workerStatutory))
                .isEqualByComparingTo(LineSums.of(wholeDay).workerStatutory());
    }

    /**
     * Correcting a day back to its original facts posts the exact negative of the first correction, line by line and
     * total by total, so the chain holds the original day again.
     */
    @Test
    void correctingADayBackToItsOriginalFacts_postsTheExactNegativeOfTheFirstCorrection() {
        Assignment a = daily(fx.company(), false, null);
        Credited day = credit(a, OCT_5, ONE_PM);
        CreditRow original = day.only();

        CorrectionResult first = post(correctedTo(a, day, SHIFT_END));
        CorrectionRow c1 = correctionOf(a, first, original.id());
        CorrectionResult back = post(correctedTo(a, day, ONE_PM));
        CorrectionRow c2 = correctionOf(a, back, original.id());

        assertThat(arrearsOf(c2.credit().id())).isEqualTo(negated(arrearsOf(c1.credit().id())));
        assertThat(correctionStatutoryOf(c2.credit().id()))
                .isEqualTo(negatedStatutory(correctionStatutoryOf(c1.credit().id())));
        CreditRow r1 = c1.credit();
        CreditRow r2 = c2.credit();
        assertThat(r2.gross()).isEqualByComparingTo(r1.gross().negate());
        assertThat(r2.workerStatutory()).isEqualByComparingTo(r1.workerStatutory().negate());
        assertThat(r2.companyStatutory()).isEqualByComparingTo(r1.companyStatutory().negate());
        assertThat(r2.fund()).isEqualByComparingTo(r1.fund().negate());
        assertThat(r2.minWageTopUp()).isEqualByComparingTo(r1.minWageTopUp().negate());
        assertThat(r2.net()).isEqualByComparingTo(r1.net().negate());
        assertThat(sum(List.of(original, r1, r2), CreditRow::net)).as("the original day again")
                .isEqualByComparingTo(original.net());
        UUID pf = cappedComponent(fx.statutoryLines(original.id()));
        assertThat(fx.runningTotalAmount(a.workerId(), OCT_1)).as("October's Employee PF is the morning's again")
                .isEqualByComparingTo(lineOf(fx.statutoryLines(original.id()), pf).amount());
        assertPreviewShows(changeTo(back, original.id()), c2);
    }

    // ================================================================================== idempotency and fingerprint

    /**
     * Posting an approval that was already posted writes nothing and answers with the first posting (its header and
     * credits; nothing "posted" this time), even when the second call brings other facts and another fingerprint: one
     * header per approval, looked up before anything is worked out (R15, P22).
     */
    @Test
    void postingTheSameApprovalAgain_writesNothing_andAnswersWithTheFirstPosting() {
        Assignment a = daily(fx.company(), false, null);
        Credited day = credit(a, OCT_5, ONE_PM);
        PayrollIngestionRequest corrected = correctedTo(a, day, SHIFT_END);
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        UUID approval = fx.correctionApproval(day.attendanceId());
        CorrectionResult first = corrections.correctDay(corrected, meta(approval, preview.fingerprint()));
        assertThat(first.alreadyPosted()).isFalse();
        WrittenRows afterFirst = fx.writtenRows(a);

        CorrectionResult again = corrections.correctDay(corrected, meta(approval, preview.fingerprint()));

        assertThat(again.alreadyPosted()).isTrue();
        assertThat(again.payrollCorrectionId()).isEqualTo(first.payrollCorrectionId());
        assertThat(again.correctionCreditIds()).containsExactlyInAnyOrderElementsOf(first.correctionCreditIds());
        assertThat(again.posted()).as("nothing posted this time").isNull();
        assertThat(fx.writtenRows(a)).isEqualTo(afterFirst);

        CorrectionResult otherFacts = corrections.correctDay(correctedTo(a, day, THREE_PM),
                meta(approval, WRONG_FINGERPRINT));

        assertThat(otherFacts.alreadyPosted()).as("the approval was posted: nothing else is").isTrue();
        assertThat(otherFacts.payrollCorrectionId()).isEqualTo(first.payrollCorrectionId());
        assertThat(fx.writtenRows(a)).isEqualTo(afterFirst);
    }

    /**
     * A fingerprint that doesn't match what the posting works out (here a well-formed one nothing has) is refused with
     * 409 and writes nothing: no header, no credit, no line. The approval is still unused afterwards, and posting it
     * with the fingerprint the preview returned works.
     */
    @Test
    void aFingerprintThatDoesntMatchTheAmounts_isRefused_andNothingIsWritten() {
        Assignment a = daily(fx.company(), false, null);
        Credited day = credit(a, OCT_5, ONE_PM);
        PayrollIngestionRequest corrected = correctedTo(a, day, SHIFT_END);
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        assertThat(preview.fingerprint()).isNotEqualTo(WRONG_FINGERPRINT);
        UUID approval = fx.correctionApproval(day.attendanceId());
        WrittenRows before = fx.writtenRows(a);

        assertThatThrownBy(() -> corrections.correctDay(corrected, meta(approval, WRONG_FINGERPRINT)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("The amounts changed since they were reviewed");

        assertThat(fx.writtenRows(a)).as("nothing written").isEqualTo(before);
        assertThat(fx.correctionHeader(approval)).isEmpty();

        CorrectionResult result = corrections.correctDay(corrected, meta(approval, preview.fingerprint()));
        assertThat(result.alreadyPosted()).isFalse();
        assertThat(fx.corrections(a.applicationId())).hasSize(1);
    }

    // ========================================================================================== Salary money

    /**
     * A Salary correction waits PENDING in the original's month while that month isn't released (AR-3), and the month's
     * release then releases it with the rest: the bulk release covers corrections too.
     */
    @Test
    void aSalaryCorrection_waitsPendingInTheOriginalsMonth_andTheMonthsReleaseReleasesItToo() {
        Company company = fx.newCompany();
        Assignment a = salary(company);
        Credited day = credit(a, OCT_5, ONE_PM);
        CreditRow original = day.only();
        assertThat(original.status()).isEqualTo("PENDING");

        CorrectionResult result = post(correctedTo(a, day, SHIFT_END));

        CorrectionRow correction = correctionOf(a, result, original.id());
        assertCorrection(correction, changeTo(result, original.id()), dayWorkedTo(a, OCT_5, SHIFT_END),
                List.of(original.id()));
        CreditRow c = correction.credit();
        assertThat(c.status()).isEqualTo("PENDING");
        assertThat(c.releaseKind()).isNull();
        assertThat(c.releasedAt()).isNull();
        assertThat(c.payrollMonth()).isEqualTo(OCT_1);
        assertThat(c.vacancyType()).isEqualTo("SALARY");

        assertThat(monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId()).creditsReleased())
                .as("the day and its correction").isEqualTo(2);
        CreditRow released = fx.credit(c.id());
        assertThat(released.status()).isEqualTo("RELEASED");
        assertThat(released.releaseKind()).isEqualTo("MONTH_RELEASE");
        assertThat(pendingIn(company.id(), OCT_1)).isZero();
    }

    /**
     * A Salary correction of a day whose month is already released goes into the next month that isn't (Q1): a released
     * month keeps what it released. It waits PENDING there, keeps its work date, and its Employee PF counts in
     * November's total, the month it is paid in.
     */
    @Test
    void aSalaryCorrectionOfAReleasedMonth_waitsPendingInTheNextMonth() {
        Company company = fx.newCompany();
        Assignment a = salary(company);
        Credited day = credit(a, OCT_5, ONE_PM);
        CreditRow original = day.only();
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
        assertThat(fx.credit(original.id()).status()).isEqualTo("RELEASED");

        CorrectionResult result = post(correctedTo(a, day, SHIFT_END));

        CreditCorrection change = changeTo(result, original.id());
        assertThat(change.payrollMonth()).as("October is released").isEqualTo(NOVEMBER);
        assertThat(change.status()).isEqualTo("PENDING");
        CorrectionRow correction = correctionOf(a, result, original.id());
        assertCorrection(correction, change, dayWorkedTo(a, OCT_5, SHIFT_END), List.of(original.id()));
        CreditRow c = correction.credit();
        assertThat(c.payrollMonth()).isEqualTo(NOV_1);
        assertThat(c.status()).isEqualTo("PENDING");
        assertThat(c.date()).as("still the day worked").isEqualTo(OCT_5);
        assertThat(pendingIn(company.id(), OCT_1)).as("nothing Pending in the released month").isZero();
        UUID pf = cappedComponent(fx.statutoryLines(original.id()));
        assertThat(fx.runningTotalAmount(a.workerId(), NOV_1)).as("the correction's PF counts in November")
                .isEqualByComparingTo(lineOf(fx.statutoryLines(c.id()), pf).amount());
    }

    /** A Salary correction of a day the worker's exit already released is RELEASED at the exit too (AR-3, AJ-21). */
    @Test
    void aSalaryCorrectionOfADayTheExitReleased_isReleasedAtTheExitToo() {
        Company company = fx.newCompany();
        Assignment a = salary(company);
        Credited day = credit(a, OCT_5, ONE_PM);
        CreditRow original = day.only();
        assertThat(ingestion.releaseAtExit(a.applicationId(), null)).isEqualTo(1);
        assertThat(fx.credit(original.id()).releaseKind()).isEqualTo("EXIT");

        CorrectionResult result = post(correctedTo(a, day, SHIFT_END));

        CorrectionRow correction = correctionOf(a, result, original.id());
        CreditRow c = correction.credit();
        assertThat(c.status()).isEqualTo("RELEASED");
        assertThat(c.releaseKind()).isEqualTo("EXIT");
        assertThat(c.payrollMonth()).as("October isn't released").isEqualTo(OCT_1);
        assertPreviewShows(changeTo(result, original.id()), correction);
    }

    // ================================================================================= Piece Rate and overtime

    /** A Piece Rate day's units corrected up (6 to 9), then down (9 to 4): each posts the units' difference. */
    @Test
    void aPieceRateDaysUnitsCorrectedUpAndDown_postTheDifferenceOfTheUnitsPay() {
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.PIECE_RATE, RATE_PER_PIECE, OCT_1, OCT_31,
                false, null, null, false);
        Credited day = credit(a, OCT_5, SHIFT_END, null, SIX_PIECES, false, Trial.NONE);
        CreditRow original = day.only();

        CorrectionResult more = post(correctedTo(a, day, SHIFT_END, null, NINE_PIECES, false, Trial.NONE));
        CorrectionRow c1 = correctionOf(a, more, original.id());
        assertCorrection(c1, changeTo(more, original.id()), pieceRateDay(a, NINE_PIECES), List.of(original.id()));
        assertThat(c1.credit().gross()).as("three more pieces").isPositive();

        CorrectionResult fewer = post(correctedTo(a, day, SHIFT_END, null, FOUR_PIECES, false, Trial.NONE));
        CorrectionRow c2 = correctionOf(a, fewer, original.id());
        assertCorrection(c2, changeTo(fewer, original.id()), pieceRateDay(a, FOUR_PIECES),
                List.of(original.id(), c1.credit().id()));
        assertThat(c2.credit().gross()).as("five pieces fewer").isNegative();
        assertThat(c2.credit().status()).isEqualTo("RELEASED");
        assertThat(c2.credit().releaseKind()).isEqualTo("AT_ONCE");
        assertThat(sum(List.of(original, c1.credit(), c2.credit()), CreditRow::gross)).as("four pieces' pay")
                .isEqualByComparingTo(LineSums.of(pieceRateDay(a, FOUR_PIECES)).gross());
    }

    /**
     * Approved overtime corrected from 2 hours to 3, then to 1, then to none (Q8): only the OVERTIME credit is
     * corrected (the day's own credit is unchanged, its minutes in the shift are the same), each time to what the
     * engine says for the new hours, and with no overtime left it is reversed in full.
     */
    @Test
    void approvedOvertimeCorrectedMoreFewerAndNone_correctsOnlyTheOvertimeCredit_untilItIsReversedInFull() {
        Assignment a = daily(fx.company(), true, null);
        Credited day = credit(a, OCT_5, EIGHT_PM, 120, null, true, Trial.NONE);
        CreditRow overtime = day.ofType("OVERTIME");
        day.ofType("DAY");

        CorrectionResult more = post(correctedTo(a, day, NINE_PM, 180, null, true, Trial.NONE));
        assertThat(more.posted().corrections()).extracting(CreditCorrection::originalCreditId)
                .as("the day's own credit is unchanged").containsExactly(overtime.id());
        CorrectionRow c1 = correctionOf(a, more, overtime.id());
        assertCorrection(c1, changeTo(more, overtime.id()), overtimeOf(a, "3"), List.of(overtime.id()));
        assertThat(c1.credit().gross()).isPositive();

        CorrectionResult fewer = post(correctedTo(a, day, SEVEN_PM, 60, null, true, Trial.NONE));
        CorrectionRow c2 = correctionOf(a, fewer, overtime.id());
        assertCorrection(c2, changeTo(fewer, overtime.id()), overtimeOf(a, "1"),
                List.of(overtime.id(), c1.credit().id()));
        assertThat(c2.credit().gross()).isNegative();

        CorrectionResult none = post(correctedTo(a, day, SHIFT_END, 0, null, true, Trial.NONE));
        assertThat(none.posted().newCreditTypes()).isEmpty();
        CorrectionRow c3 = correctionOf(a, none, overtime.id());
        assertCorrection(c3, changeTo(none, overtime.id()), null,
                List.of(overtime.id(), c1.credit().id(), c2.credit().id()));
        List<CreditRow> chain = Stream.of(overtime.id(), c1.credit().id(), c2.credit().id(), c3.credit().id())
                .map(fx::credit).toList();
        assertThat(sum(chain, CreditRow::gross)).as("the overtime is reversed in full").isEqualByComparingTo(ZERO);
        assertThat(sum(chain, CreditRow::net)).isEqualByComparingTo(ZERO);
        assertThat(fx.corrections(a.applicationId())).as("never a correction of the day's own credit")
                .allSatisfy(r -> assertThat(r.correctsCreditId()).isEqualTo(overtime.id()));
    }

    /**
     * Overtime added to a day that has no OVERTIME credit: the correction doesn't write it (the day's own credit is
     * unchanged, so nothing is posted, but the approval is recorded); the preview lists it as a new credit type, and
     * the normal crediting makes it once attendance sends the corrected day again (step 2a-2).
     */
    @Test
    void overtimeAddedToADayWithoutAnOvertimeCredit_isListedAsANewCredit_andNotWrittenByTheCorrection() {
        Assignment a = daily(fx.company(), true, null);
        Credited day = credit(a, OCT_5, SHIFT_END, null, null, true, Trial.NONE);
        day.ofType("DAY");
        PayrollIngestionRequest withOvertime = correctedTo(a, day, SEVEN_PM, 60, null, true, Trial.NONE);

        CorrectionResult result = post(withOvertime);

        assertThat(result.posted().newCreditTypes()).containsExactly("OVERTIME");
        assertThat(result.posted().corrections()).as("the day's own credit is unchanged").isEmpty();
        assertThat(result.correctionCreditIds()).isEmpty();
        assertThat(fx.corrections(a.applicationId())).isEmpty();
        assertThat(fx.correctionHeader(approvalOf(result))).as("the approval is recorded all the same").isPresent();
        assertThat(originalsOn(a, OCT_5)).extracting(CreditRow::type).containsExactly("DAY");

        assertThat(ingestion.ingestDay(withOvertime)).as("the normal crediting makes the overtime credit").isEqualTo(1);
        assertThat(originalsOn(a, OCT_5)).extracting(CreditRow::type).containsExactlyInAnyOrder("DAY", "OVERTIME");
    }

    // ================================================================================================ the trial

    /**
     * An unpaid trial's HELD day corrected to a morning: the (negative) correction is HELD too and adds nothing to the
     * totals yet. The trial's release then makes both payable (RELEASED at once, Daily) and adds both credits' lines
     * to October's running total, the negative one included: the total ends at the morning's Employee PF.
     */
    @Test
    void aHeldTrialDaysCorrection_isHeldToo_andTheTrialsReleaseMovesBothAndAddsTheirLines() {
        Assignment a = daily(fx.newCompany(), false, 4);
        Credited day = credit(a, OCT_5, SHIFT_END, null, null, false, UNPAID_TRIAL_UNDECIDED);
        CreditRow original = day.only();
        assertThat(original.status()).isEqualTo("HELD");
        PayResult morning = dayWorkedTo(a, OCT_5, ONE_PM);

        CorrectionResult result = post(correctedTo(a, day, ONE_PM, null, null, false, UNPAID_TRIAL_UNDECIDED));

        CorrectionRow correction = correctionOf(a, result, original.id());
        assertCorrection(correction, changeTo(result, original.id()), morning, List.of(original.id()));
        CreditRow c = correction.credit();
        assertThat(c.status()).isEqualTo("HELD");
        assertThat(c.releaseKind()).isNull();
        assertThat(c.trial()).as("keeps the original's trial label").isTrue();
        assertThat(c.gross()).isNegative();
        assertThat(fx.runningTotalAmount(a.workerId(), OCT_1)).as("nothing HELD counts yet").isEqualByComparingTo(ZERO);

        ingestion.releaseHeldCredits(a.applicationId());

        assertThat(List.of(fx.credit(original.id()), fx.credit(c.id()))).allSatisfy(released -> {
            assertThat(released.status()).isEqualTo("RELEASED");
            assertThat(released.releaseKind()).isEqualTo("AT_ONCE");
            assertThat(released.payrollMonth()).isEqualTo(OCT_1);
        });
        UUID pf = cappedComponent(fx.statutoryLines(original.id()));
        assertThat(fx.runningTotalAmount(a.workerId(), OCT_1)).as("the day's PF and its correction's negative PF")
                .isEqualByComparingTo(statutoryOf(morning).get(pf).amount())
                .isEqualByComparingTo(fx.cappedStatutoryTotal(a.workerId(), OCT_1, OCT_31));
    }

    /** A trial forfeited at its end forfeits its HELD corrections with its HELD days; nothing reaches the totals. */
    @Test
    void forfeitingATrial_forfeitsItsHeldCorrectionsToo() {
        Assignment a = daily(fx.newCompany(), false, 4);
        Credited day = credit(a, OCT_5, SHIFT_END, null, null, false, UNPAID_TRIAL_UNDECIDED);
        CreditRow original = day.only();
        CorrectionResult result = post(correctedTo(a, day, ONE_PM, null, null, false, UNPAID_TRIAL_UNDECIDED));
        CorrectionRow correction = correctionOf(a, result, original.id());
        assertThat(correction.credit().status()).isEqualTo("HELD");

        ingestion.forfeitHeldCredits(a.applicationId());

        assertThat(fx.credit(original.id()).status()).isEqualTo("FORFEITED");
        assertThat(fx.credit(correction.credit().id()).status()).isEqualTo("FORFEITED");
        assertThat(fx.runningTotalAmount(a.workerId(), OCT_1)).isEqualByComparingTo(ZERO);
    }

    /**
     * A FORFEITED day is never corrected and never counted as posted (Q7): no correction credit, the preview lists it
     * under "not corrected" (and doesn't call its type new), and the approval is still recorded. A correction never
     * re-decides a trial.
     */
    @Test
    void aForfeitedDay_isNeverCorrected_andThePreviewListsItAsNotCorrected() {
        Assignment a = daily(fx.newCompany(), false, 4);
        Credited day = credit(a, OCT_5, ONE_PM, null, null, false, UNPAID_TRIAL_UNDECIDED);
        CreditRow original = day.only();
        ingestion.forfeitHeldCredits(a.applicationId());
        assertThat(fx.credit(original.id()).status()).isEqualTo("FORFEITED");

        CorrectionResult result = post(correctedTo(a, day, SHIFT_END, null, null, false, UNPAID_TRIAL_UNDECIDED));

        CorrectionPreview posted = result.posted();
        assertThat(posted.corrections()).isEmpty();
        assertThat(posted.notCorrected()).hasSize(1).allSatisfy(text -> assertThat(text).isNotBlank());
        assertThat(posted.newCreditTypes()).as("the day has its DAY credit, forfeited").isEmpty();
        assertThat(posted.grossChange()).isEqualByComparingTo(ZERO);
        assertThat(result.correctionCreditIds()).isEmpty();
        assertThat(fx.corrections(a.applicationId())).isEmpty();
        assertThat(fx.correctionHeader(approvalOf(result))).isPresent();
        assertThat(fx.credit(original.id()).status()).as("still forfeited").isEqualTo("FORFEITED");
    }

    // ===================================================================================== the Employee PF ceiling

    /**
     * Q12's limited-part rule with a month near the Employee PF ceiling. One worker at two companies: B's ₹1,000 day of
     * 5 Oct, 09:00-13:00, is the worker's first October credit; then five ₹5,900 days at A bring October's total close
     * to the ceiling. Correcting B's day to the whole day raises its PF by more than the headroom, so the line is cut
     * to the headroom, the rest is "not deducted" (recorded as limited, explained on the line and in the warnings,
     * CORRECTION_LIMITED raised) and October stands at the ceiling. Rows without a ceiling take their difference in
     * full. Correcting the day back to the morning first uses up the limited part (it was never deducted) and refunds
     * only the rest, which lowers October's total back to where it was.
     *
     * <p>The expected amounts follow the rule with the brief's names: the target month's {@code monthUsed}, its
     * {@code monthlyCap} (wage ceiling x rate), the {@code effectiveDelta} (target less what the chain posted plus its
     * limited part) and {@code limitedSoFar}; nothing is hardcoded but the scenario.</p>
     */
    @Test
    void anIncreaseAboveThePfCeilingIsCut_andALaterDecreaseFirstUsesUpTheCutPart() {
        UUID worker = fx.newWorker();
        Assignment b = fx.assign(worker, fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null,
                null, false);
        Assignment big = fx.assign(worker, fx.newCompany(), VacancyType.DAILY, BIG_DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        Credited day = credit(b, OCT_5, ONE_PM);
        CreditRow original = day.only();
        for (LocalDate date = OCT_6; !date.isAfter(OCT_10); date = date.plusDays(1)) {
            credit(big, date, SHIFT_END);
        }
        List<BigDecimal> ceilings = fx.monthlyCeilingAmounts(worker);
        assertThat(ceilings).as("one capped statutory row (Employee PF), one rate").hasSize(1);
        BigDecimal monthlyCap = ceilings.get(0);
        BigDecimal monthUsed = fx.runningTotalAmount(worker, OCT_1);
        BigDecimal headroom = monthlyCap.subtract(monthUsed);
        assertThat(fx.cappedLineCount(worker)).as("no credit was cut so far").isZero();
        List<StatutoryLine> originalLines = fx.statutoryLines(original.id());
        UUID pf = cappedComponent(originalLines);
        BigDecimal originalPf = lineOf(originalLines, pf).amount();
        PayResult wholeDay = dayWorkedTo(b, OCT_5, SHIFT_END);
        BigDecimal increase = statutoryOf(wholeDay).get(pf).amount().subtract(originalPf);
        assertThat(headroom).as("October's headroom is less than the increase").isPositive().isLessThan(increase);
        BigDecimal limited = increase.subtract(headroom);

        CorrectionResult up = post(correctedTo(b, day, SHIFT_END));

        CreditCorrection change = changeTo(up, original.id());
        StatutoryChange pfUp = statutoryChange(change, pf);
        assertThat(pfUp.amountChange()).as("cut to the headroom").isEqualByComparingTo(headroom);
        assertThat(pfUp.notDeducted()).as("the part the ceiling cut").isEqualByComparingTo(limited);
        assertThat(pfUp.baseChange()).as("the base changes in full")
                .isEqualByComparingTo(statutoryOf(wholeDay).get(pf).base().subtract(lineOf(originalLines, pf).base()));
        assertThat(change.warnings()).as("the cut is explained")
                .anySatisfy(w -> assertThat(w).contains("not deducted").contains(PayText.inr(limited)));
        Map<UUID, StatutoryAmounts> inFull = statutoryDifference(statutoryOf(wholeDay),
                postedStatutory(List.of(original.id())));
        Map<UUID, StatutoryAmounts> uncapped = allBut(inFull, pf);
        assertThat(uncapped).as("rows without a ceiling change too (Employer EPF, ESIC, ...)").isNotEmpty();
        assertThat(allBut(statutoryOf(change), pf)).as("rows without a ceiling take their difference in full")
                .isEqualTo(uncapped);
        assertThat(change.statutory()).filteredOn(s -> !s.statutoryComponentId().equals(pf))
                .as("and none of them is cut").hasSize(uncapped.size())
                .allSatisfy(s -> assertThat(s.notDeducted()).isEqualByComparingTo(ZERO));
        CorrectionRow c1 = correctionOf(b, up, original.id());
        assertThat(allBut(correctionStatutoryOf(c1.credit().id()), pf)).as("and are saved in full")
                .isEqualTo(uncapped);
        assertThat(c1.credit().companyStatutory()).as("the company's rows have no ceiling: their change in full")
                .isPositive()
                .isEqualByComparingTo(totalPaidBy(inFull, "COMPANY"));
        assertThat(arrearsOf(c1.credit().id())).as("the earnings change in full")
                .isEqualTo(earningDifference(earningsOf(wholeDay), postedEarnings(List.of(original.id()))));
        StatutoryLine pfLine = lineOf(fx.statutoryLines(c1.credit().id()), pf);
        assertThat(pfLine.amount()).isEqualByComparingTo(headroom);
        assertThat(pfLine.rateId()).as("the original's rate row").isEqualTo(lineOf(originalLines, pf).rateId());
        assertThat(pfLine.note()).as("the line explains the cut").contains("not deducted");
        assertThat(fx.anomaliesOn(c1.credit().id())).containsExactly("CORRECTION_LIMITED");
        assertThat(fx.runningTotalAmount(worker, OCT_1)).as("October stands at its ceiling")
                .isEqualByComparingTo(monthlyCap);
        assertThat(snapshotAmount(c1, "limitedChange", pf)).as("the limited part is recorded")
                .isEqualByComparingTo(limited);
        assertPreviewShows(change, c1);

        CorrectionResult down = post(correctedTo(b, day, ONE_PM));

        BigDecimal effectiveDelta = originalPf.subtract(originalPf.add(pfLine.amount()).add(limited));
        BigDecimal fromLimited = limited.min(effectiveDelta.negate());
        BigDecimal refund = effectiveDelta.add(fromLimited);
        assertThat(refund).as("part of the decrease is refunded").isNegative();
        StatutoryChange pfDown = statutoryChange(changeTo(down, original.id()), pf);
        assertThat(pfDown.amountChange()).as("the limited part first, then the refund").isEqualByComparingTo(refund);
        assertThat(pfDown.notDeducted()).isEqualByComparingTo(ZERO);
        CorrectionRow c2 = correctionOf(b, down, original.id());
        assertThat(lineOf(fx.statutoryLines(c2.credit().id()), pf).amount()).isEqualByComparingTo(refund);
        assertThat(fx.runningTotalAmount(worker, OCT_1)).as("the refund lowers October's total")
                .isEqualByComparingTo(monthlyCap.add(refund))
                .isEqualByComparingTo(monthUsed);
        assertThat(snapshotAmount(c2, "limitedChange", pf)).as("the limited part used up")
                .isEqualByComparingTo(fromLimited.negate());
        assertThat(fx.anomaliesOn(c2.credit().id())).doesNotContain("CORRECTION_LIMITED");
        assertThat(fx.creditAnomalyCount(worker, "CORRECTION_LIMITED")).isEqualTo(1);
    }

    /**
     * A refund in a month whose total can't carry it: the day's month (October) is released, so its reversal goes into
     * November, where the worker has taken no Employee PF yet. The credit refunds the PF in full, November's total
     * stays at zero (never below), the shortfall is recorded on the correction, and October keeps what it released.
     */
    @Test
    void aRefundLargerThanTheMonthsTotal_lowersItOnlyToZero_andRecordsTheShortfall() {
        Company company = fx.newCompany();
        Assignment a = daily(company, false, null);
        Credited day = credit(a, OCT_5, SHIFT_END);
        CreditRow original = day.only();
        List<StatutoryLine> originalLines = fx.statutoryLines(original.id());
        UUID pf = cappedComponent(originalLines);
        BigDecimal originalPf = lineOf(originalLines, pf).amount();
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());

        CorrectionResult result = post(absentOn(a, day));

        CreditCorrection change = changeTo(result, original.id());
        assertThat(change.payrollMonth()).as("October is released").isEqualTo(NOVEMBER);
        assertThat(change.status()).isEqualTo("RELEASED");
        assertThat(change.releaseKind()).isEqualTo("AT_ONCE");
        assertThat(statutoryChange(change, pf).amountChange()).as("refunded in full on the credit")
                .isEqualByComparingTo(originalPf.negate());
        CorrectionRow correction = correctionOf(a, result, original.id());
        assertThat(correction.credit().payrollMonth()).isEqualTo(NOV_1);
        assertCorrection(correction, change, null, List.of(original.id()));
        assertThat(fx.runningTotalAmount(a.workerId(), NOV_1)).as("November's total never goes below zero")
                .isEqualByComparingTo(ZERO);
        assertThat(fx.runningTotalAmount(a.workerId(), OCT_1)).as("October keeps what it released")
                .isEqualByComparingTo(originalPf);
        assertThat(snapshotAmount(correction, "runningTotalShortfall", pf))
                .as("what November's total couldn't take off").isEqualByComparingTo(originalPf);
    }

    /**
     * A HELD day whose month was released while its unpaid trial waited (a release leaves HELD credits HELD): its
     * corrections go into November (Q1), where the worker's Employee PF (six ₹5,900 days at another company) already
     * stands at its ceiling. Corrected to an absence, the day gets a HELD refund there; corrected back to its original
     * facts, it gets the exact reverse, its Employee PF in full and nothing cut. The month's HELD lines count against
     * the ceiling with their sign, as for a new credit (plan §18 AP-2), so the HELD refund frees exactly what the
     * reverse takes (counted as zero, it left no headroom and the whole increase was cut). The trial's release then
     * pays the original into its own month (October: released, not fully closed) and the two corrections into
     * November, where they net to nothing. {@code assertCorrection} expects every line in full: here that is the point.
     */
    @Test
    void aHeldDayCorrectedToAbsentInALaterMonthAndBack_postsTheExactReverseEvenAtThatMonthsPfCeiling() {
        UUID worker = fx.newWorker();
        Company trialCompany = fx.newCompany();
        Assignment a = fx.assign(worker, trialCompany, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null, 4,
                false);
        Credited day = credit(a, OCT_5, SHIFT_END, null, null, false, UNPAID_TRIAL_UNDECIDED);
        CreditRow original = day.only();
        assertThat(original.status()).isEqualTo("HELD");
        List<StatutoryLine> originalLines = fx.statutoryLines(original.id());
        UUID pf = cappedComponent(originalLines);
        BigDecimal originalPf = lineOf(originalLines, pf).amount();
        assertThat(originalPf).as("the day takes Employee PF").isPositive();
        assertThat(monthCloses.closeEarnings(trialCompany.id(), OCTOBER, fx.adminId()).creditsReleased()).isZero();
        assertThat(fx.credit(original.id()).status()).as("October is released, its HELD day stays HELD")
                .isEqualTo("HELD");
        Assignment big = fx.assign(worker, fx.newCompany(), VacancyType.DAILY, BIG_DAILY_RATE, NOV_1, NOV_30, false,
                null, null, false);
        for (LocalDate date = NOV_2; !date.isAfter(NOV_7); date = date.plusDays(1)) {
            credit(big, date, SHIFT_END);
        }
        List<BigDecimal> ceilings = fx.monthlyCeilingAmounts(worker);
        assertThat(ceilings).as("one capped statutory row (Employee PF), one rate").hasSize(1);
        BigDecimal monthlyCap = ceilings.get(0);
        assertThat(fx.runningTotalAmount(worker, NOV_1)).as("November's Employee PF stands at its ceiling")
                .isEqualByComparingTo(monthlyCap);

        CorrectionResult away = post(absentOn(a, day, UNPAID_TRIAL_UNDECIDED));

        CreditCorrection refund = changeTo(away, original.id());
        assertThat(refund.payrollMonth()).as("October is released").isEqualTo(NOVEMBER);
        assertThat(refund.status()).as("its original is HELD").isEqualTo("HELD");
        assertThat(refund.releaseKind()).isNull();
        assertThat(statutoryChange(refund, pf).amountChange()).isEqualByComparingTo(originalPf.negate());
        CorrectionRow c1 = correctionOf(a, away, original.id());
        assertCorrection(c1, refund, null, List.of(original.id()));
        assertThat(c1.credit().payrollMonth()).isEqualTo(NOV_1);
        assertThat(lineOf(fx.statutoryLines(c1.credit().id()), pf).amount())
                .isEqualByComparingTo(originalPf.negate());

        CorrectionResult back = post(correctedTo(a, day, SHIFT_END, null, null, false, UNPAID_TRIAL_UNDECIDED));

        CreditCorrection reverse = changeTo(back, original.id());
        assertThat(reverse.payrollMonth()).isEqualTo(NOVEMBER);
        assertThat(reverse.status()).isEqualTo("HELD");
        StatutoryChange pfBack = statutoryChange(reverse, pf);
        assertThat(pfBack.amountChange()).as("the Employee PF in full, at November's ceiling")
                .isEqualByComparingTo(originalPf);
        assertThat(pfBack.notDeducted()).as("nothing cut").isEqualByComparingTo(ZERO);
        assertThat(reverse.warnings()).isEmpty();
        CorrectionRow c2 = correctionOf(a, back, original.id());
        assertCorrection(c2, reverse, dayWorkedTo(a, OCT_5, SHIFT_END), List.of(original.id(), c1.credit().id()));
        assertThat(arrearsOf(c2.credit().id())).as("the exact reverse of the refund")
                .isEqualTo(negated(arrearsOf(c1.credit().id())));
        assertThat(correctionStatutoryOf(c2.credit().id()))
                .isEqualTo(negatedStatutory(correctionStatutoryOf(c1.credit().id())));
        assertThat(c2.credit().workerStatutory()).isEqualByComparingTo(c1.credit().workerStatutory().negate());
        assertThat(c2.credit().net()).isEqualByComparingTo(c1.credit().net().negate());
        assertThat(c2.credit().payrollMonth()).isEqualTo(NOV_1);
        assertThat(fx.anomaliesOn(c2.credit().id())).as("no CORRECTION_LIMITED: nothing was cut").isEmpty();
        assertThat(fx.snapshotValue(c2.credit().id(), "limitedChange", pf.toString()))
                .as("nothing recorded as limited").isEmpty();
        assertThat(fx.runningTotalAmount(worker, OCT_1)).as("nothing HELD counts yet").isEqualByComparingTo(ZERO);
        assertThat(fx.runningTotalAmount(worker, NOV_1)).isEqualByComparingTo(monthlyCap);

        ingestion.releaseHeldCredits(a.applicationId());

        List<CreditRow> released = Stream.of(original.id(), c1.credit().id(), c2.credit().id()).map(fx::credit)
                .toList();
        assertThat(released).extracting(CreditRow::status).containsExactly("RELEASED", "RELEASED", "RELEASED");
        assertThat(released).extracting(CreditRow::releaseKind).containsExactly("AT_ONCE", "AT_ONCE", "AT_ONCE");
        assertThat(released).extracting(CreditRow::payrollMonth).as("the original in its month, the two in November")
                .containsExactly(OCT_1, NOV_1, NOV_1);
        assertThat(fx.runningTotalAmount(worker, OCT_1)).as("October takes the original's Employee PF")
                .isEqualByComparingTo(originalPf);
        assertThat(fx.runningTotalAmount(worker, NOV_1)).as("the two corrections net to nothing in November")
                .isEqualByComparingTo(monthlyCap);
    }

    /**
     * A HELD refund released on its own into a month with no total of its own: the trial day's month (October) was
     * released while the trial waited, so the day corrected to an absence gets a HELD correction in November, where the
     * worker has taken no Employee PF. At the trial's release the original adds its Employee PF to October, and the
     * refund, alone in November, takes November's total down only to zero, never below (what it couldn't take off is
     * only logged: the released correction's snapshot can't change any more).
     */
    @Test
    void aHeldRefundReleasedAloneIntoALaterMonth_lowersThatMonthsTotalOnlyToZero() {
        Company company = fx.newCompany();
        Assignment a = daily(company, false, 4);
        Credited day = credit(a, OCT_5, SHIFT_END, null, null, false, UNPAID_TRIAL_UNDECIDED);
        CreditRow original = day.only();
        assertThat(original.status()).isEqualTo("HELD");
        List<StatutoryLine> originalLines = fx.statutoryLines(original.id());
        UUID pf = cappedComponent(originalLines);
        BigDecimal originalPf = lineOf(originalLines, pf).amount();
        assertThat(originalPf).as("the day takes Employee PF").isPositive();
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());

        CorrectionResult result = post(absentOn(a, day, UNPAID_TRIAL_UNDECIDED));

        CreditCorrection change = changeTo(result, original.id());
        assertThat(change.payrollMonth()).as("October is released").isEqualTo(NOVEMBER);
        assertThat(change.status()).isEqualTo("HELD");
        assertThat(statutoryChange(change, pf).amountChange()).isEqualByComparingTo(originalPf.negate());
        CorrectionRow refund = correctionOf(a, result, original.id());
        assertCorrection(refund, change, null, List.of(original.id()));
        assertThat(fx.runningTotalAmount(a.workerId(), OCT_1)).as("nothing HELD counts yet")
                .isEqualByComparingTo(ZERO);
        assertThat(fx.runningTotalAmount(a.workerId(), NOV_1)).as("no Employee PF in November")
                .isEqualByComparingTo(ZERO);

        ingestion.releaseHeldCredits(a.applicationId());

        List<CreditRow> released = Stream.of(original.id(), refund.credit().id()).map(fx::credit).toList();
        assertThat(released).extracting(CreditRow::status).containsExactly("RELEASED", "RELEASED");
        assertThat(released).extracting(CreditRow::payrollMonth).as("each in its own month")
                .containsExactly(OCT_1, NOV_1);
        assertThat(fx.runningTotalAmount(a.workerId(), OCT_1)).as("October takes the original's Employee PF")
                .isEqualByComparingTo(originalPf);
        assertThat(fx.runningTotalAmount(a.workerId(), NOV_1)).as("November's total goes down only to zero")
                .isEqualByComparingTo(ZERO);
    }

    // ============================================================================================== deductions

    /**
     * Q13: a whole ₹1,000 day took a ₹100 recurring deduction; corrected to half an hour, the day can't carry ₹100
     * under any wall setting (the half hour's wages are less). The correction takes and refunds no deductions (0 on it,
     * no deduction line, the original keeps its line: refunds aren't automatic yet), warns staff, and raises
     * DEDUCTION_OVER_WALL on itself. The kept deduction is more than the half hour's net, so the worker's October net
     * (this one day) is now below zero: the correction, which took it there, also gets MONTH_NET_NEGATIVE (step 2a-2,
     * plan §18 AS-62). A released November day at another company keeps the worker's wallet above zero, so the wallet
     * (v1, slice 3) lets the correction through: only October goes below zero.
     */
    @Test
    void aDayCorrectedTooSmallForItsDeductions_warnsStaff_andTheCorrectionTakesNoDeductions() {
        Assignment a = daily(fx.newCompany(), false, null);
        fx.recurringDeduction(a, DAILY_DEDUCTION);
        Assignment cover = fx.assign(a.workerId(), fx.newCompany(), VacancyType.DAILY, DAILY_RATE, NOV_1, NOV_30,
                false, null, null, false);
        credit(cover, NOV_2, SHIFT_END);
        Credited day = credit(a, OCT_5, SHIFT_END);
        CreditRow original = day.only();
        assertThat(original.deductions()).as("the whole day took the deduction").isPositive();
        PayResult halfHour = dayWorkedTo(a, OCT_5, NINE_THIRTY_AM);
        LineSums halfHourSums = LineSums.of(halfHour);
        assertThat(original.deductions()).as("more than the half hour's wages: no wall lets it through")
                .isGreaterThan(halfHourSums.gross().subtract(halfHourSums.fund()));

        CorrectionResult result = post(correctedTo(a, day, NINE_THIRTY_AM));

        CreditCorrection change = changeTo(result, original.id());
        assertThat(change.warnings()).anySatisfy(w -> assertThat(w)
                .contains(PayText.inr(original.deductions()))
                .contains("settle the difference by hand"));
        CorrectionRow correction = correctionOf(a, result, original.id());
        assertCorrection(correction, change, halfHour, List.of(original.id()));
        assertThat(deductionLines(correction.credit().id())).as("a correction claims no deduction").isZero();
        assertThat(fx.anomaliesOn(correction.credit().id())).containsExactly("DEDUCTION_OVER_WALL",
                "MONTH_NET_NEGATIVE");
        assertThat(deductionTotal(original.id())).as("the original keeps its deduction")
                .isEqualByComparingTo(original.deductions());
    }

    // ================================================================================================ the guard

    /**
     * The reproduce guard (TR-CC-03): a saved earning line of the original no longer matches what the engine works out
     * from the credit's saved inputs (tampered here with SQL), so neither the preview nor the posting can trust a
     * difference against it. Both refuse (422) and nothing is written.
     */
    @Test
    void aCreditThatCantBeWorkedOutAgainFromWhatItSaved_isRefused_andNothingIsWritten() {
        Assignment a = daily(fx.company(), false, null);
        Credited day = credit(a, OCT_5, ONE_PM);
        jdbc.update("UPDATE payroll_credit_earning SET amount = amount + 1 WHERE id = (SELECT id FROM "
                        + "payroll_credit_earning WHERE payroll_credit_id = ? ORDER BY amount DESC, id LIMIT 1)",
                day.only().id());

        assertRefusedAndNothingWritten(a, day, "can't be worked out again exactly");
    }

    /**
     * The law guard on the versions (plan §18 AT-7): the original's snapshot names a statutory category version that
     * doesn't exist (a version id changed with SQL), so the law it was paid under can't be built again
     * ({@code PayRulesReader.lawOfVersions} finds no such version). Both the preview and the posting refuse (422), and
     * nothing is written.
     *
     * <p>A version that exists but is no longer the date's (a late government notice replaced it) is not refused since
     * step 2a-3: the day is worked out again under it, and the corrected facts are priced under the versions the day
     * was last priced under ({@code LateNoticeFactCorrectionIntegrationTest}).</p>
     */
    @Test
    void aSnapshotNamingAStatutoryVersionThatDoesntExist_isRefused_andNothingIsWritten() {
        Assignment a = daily(fx.company(), false, null);
        Credited day = credit(a, OCT_5, ONE_PM);
        UUID creditId = day.only().id();
        String versionId = jdbc.queryForObject("SELECT settings_snapshot -> 'statutoryVersions' -> 0 ->> 'versionId' "
                + "FROM payroll_credit WHERE id = ?", String.class, creditId);
        assertThat(versionId).as("the credit saved the statutory versions it used").isNotNull();
        jdbc.update("UPDATE payroll_credit SET settings_snapshot = replace(settings_snapshot::text, ?, ?)::jsonb "
                + "WHERE id = ?", versionId, UUID.randomUUID().toString(), creditId);

        assertRefusedAndNothingWritten(a, day, "changed after the day was paid");
    }

    /**
     * The reproduce guard on a statutory line: a saved line names another valid rate row of its component (swapped with
     * SQL) than the law its credit was paid under, the versions its snapshot names, gives. The credit no longer matches
     * what it saved, so it is refused as one that can't be worked out again (422, TR-CC-03), and nothing is written.
     *
     * <p>Skipped when the database has no other rate row for the component: the seeded database has one per component
     * (version 1 of each category), and another exists only once a later statutory version was saved. The version case
     * above doesn't stand in for it: a version that can't be found trips the check of the statutory versions, a
     * different branch with another message. This per-line rate check always runs in {@code CreditReplayLoaderTest}, a
     * unit test with the law mocked.</p>
     */
    @Test
    void aStatutoryLineSavedWithAnotherRateRowOfItsComponent_isRefusedAsNotReproducible() {
        Assignment a = daily(fx.company(), false, null);
        Credited day = credit(a, OCT_5, ONE_PM);
        UUID creditId = day.only().id();
        StatutoryLine line = fx.statutoryLines(creditId).get(0);
        Optional<UUID> otherRate = jdbc.queryForList("SELECT id FROM statutory_component_rate "
                        + "WHERE statutory_component_id = ? AND id <> ? ORDER BY id LIMIT 1", UUID.class,
                line.componentId(), line.rateId()).stream().findFirst();
        assumeTrue(otherRate.isPresent(), "No other rate row of statutory component " + line.componentId()
                + " exists in this database, so there is no valid row to swap in");
        jdbc.update("UPDATE payroll_credit_statutory SET statutory_component_rate_id = ? WHERE payroll_credit_id = ? "
                + "AND statutory_component_id = ?", otherRate.get(), creditId, line.componentId());

        assertRefusedAndNothingWritten(a, day, "can't be worked out again exactly");
    }

    // ============================================================================================ the scenarios

    /** A Daily ₹1,000 assignment for October for a new worker; an unpaid trial of {@code unpaidTrialHours} if given. */
    private Assignment daily(Company company, boolean overtimeAllowed, Integer unpaidTrialHours) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, overtimeAllowed, null,
                unpaidTrialHours, false);
    }

    /** A Salary ₹20,000-a-month assignment for October for a new worker at {@code company}. */
    private Assignment salary(Company company) {
        return fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31, false, null, null,
                false);
    }

    /** A credited day: its date, the attendance row it was credited from, and its credits (the originals). */
    private record Credited(LocalDate date, UUID attendanceId, List<CreditRow> credits) {

        /** The day's one credit. */
        CreditRow only() {
            assertThat(credits).as("one credit on %s", date).hasSize(1);
            return credits.get(0);
        }

        /** The day's credit of one type. */
        CreditRow ofType(String type) {
            List<CreditRow> found = credits.stream().filter(c -> c.type().equals(type)).toList();
            assertThat(found).as("one %s credit on %s", type, date).hasSize(1);
            return found.get(0);
        }
    }

    /** A Daily or Salary day worked 09:00 to {@code checkOut} (no overtime, no trial), credited; see the full form. */
    private Credited credit(Assignment a, LocalDate date, LocalTime checkOut) {
        return credit(a, date, checkOut, null, null, false, Trial.NONE);
    }

    /**
     * Inserts the day's attendance row (09:00 to {@code checkOut}, with its approved overtime) and hands the day to
     * payroll as attendance does once it is final; returns the row and the day's credits.
     */
    private Credited credit(Assignment a, LocalDate date, LocalTime checkOut, Integer overtimeMinutes,
                            BigDecimal units, boolean overtimeAllowed, Trial trial) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, checkOut, overtimeMinutes);
        int made = ingestion.ingestDay(workedTo(a, date, attendanceId, checkOut, overtimeMinutes, units,
                overtimeAllowed, trial));
        assertThat(made).as("credits made for %s", date).isPositive();
        return new Credited(date, attendanceId, originalsOn(a, date));
    }

    /** What attendance sends for a day worked 09:00 to {@code checkOut}: to credit it, or as its corrected facts. */
    private static PayrollIngestionRequest workedTo(Assignment a, LocalDate date, UUID attendanceId,
                                                    LocalTime checkOut, Integer overtimeMinutes, BigDecimal units,
                                                    boolean overtimeAllowed, Trial trial) {
        return CreditTestFixture.request(a, overtimeAllowed, trial, CreditTestFixture.worked(date, attendanceId,
                SHIFT_START, checkOut, false, overtimeMinutes, units, false));
    }

    /** The credited day's corrected facts: worked 09:00 to {@code checkOut} (no overtime, no units, no trial). */
    private static PayrollIngestionRequest correctedTo(Assignment a, Credited day, LocalTime checkOut) {
        return correctedTo(a, day, checkOut, null, null, false, Trial.NONE);
    }

    /** The credited day's corrected facts: worked 09:00 to {@code checkOut}, with this overtime and these units. */
    private static PayrollIngestionRequest correctedTo(Assignment a, Credited day, LocalTime checkOut,
                                                       Integer overtimeMinutes, BigDecimal units,
                                                       boolean overtimeAllowed, Trial trial) {
        return workedTo(a, day.date(), day.attendanceId(), checkOut, overtimeMinutes, units, overtimeAllowed, trial);
    }

    /** The credited day's corrected facts: the worker didn't come (the attendance row stays). */
    private static PayrollIngestionRequest absentOn(Assignment a, Credited day) {
        return absentOn(a, day, Trial.NONE);
    }

    /** The same for a day of a vacancy with this trial (attendance sends the day's trial with its facts). */
    private static PayrollIngestionRequest absentOn(Assignment a, Credited day, Trial trial) {
        return CreditTestFixture.request(a, false, trial, Day.absent(day.date(), false, day.attendanceId()));
    }

    /** The day's original credits (not its corrections). */
    private List<CreditRow> originalsOn(Assignment a, LocalDate date) {
        return fx.credits(a.applicationId()).stream()
                .filter(c -> c.date().equals(date) && !"CORRECTION".equals(c.type()))
                .toList();
    }

    // ============================================================================================ the targets

    /** What the engine says a Daily or Salary day worked 09:00 to {@code checkOut} pays (its DAY / SALARY_DAY). */
    private PayResult dayWorkedTo(Assignment a, LocalDate date, LocalTime checkOut) {
        boolean salary = a.type() == VacancyType.SALARY;
        return fx.preview(a, salary ? CreditKind.SALARY_DAY : CreditKind.DAY, date, salary ? null : PAID_HOURS, null,
                1, null, CreditTestFixture.share(CreditTestFixture.minutesInShift(SHIFT_START, checkOut)));
    }

    /** What the engine says a whole Piece Rate day of 5 Oct with {@code units} pieces pays. */
    private PayResult pieceRateDay(Assignment a, BigDecimal units) {
        return fx.preview(a, CreditKind.DAY, OCT_5, PAID_HOURS, units, 1, null, BigDecimal.ONE);
    }

    /** What the engine says {@code hours} of approved overtime on 5 Oct pay (the OVERTIME credit). */
    private PayResult overtimeOf(Assignment a, String hours) {
        return fx.preview(a, CreditKind.OVERTIME, OCT_5, PAID_HOURS, 1, new BigDecimal(hours));
    }

    // ============================================================================================ posting

    /**
     * Reviews the corrected day (the preview) and posts it as a reviewer would: under a new approval of the day's
     * attendance row, asked for by the test admin and approved by a second admin, with the fingerprint the preview
     * returned. Checks it was a first posting of exactly what was reviewed.
     */
    private CorrectionResult post(PayrollIngestionRequest corrected) {
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        UUID approval = fx.correctionApproval(corrected.day().attendanceId());
        CorrectionResult result = corrections.correctDay(corrected, meta(approval, preview.fingerprint()));
        assertThat(result.alreadyPosted()).as("a first posting").isFalse();
        assertThat(result.payrollCorrectionId()).isNotNull();
        assertThat(result.posted()).as("what was posted").isNotNull();
        assertThat(result.posted().fingerprint()).as("posted what was reviewed").isEqualTo(preview.fingerprint());
        assertThat(result.correctionCreditIds()).as("one credit per change")
                .hasSize(preview.corrections().size());
        return result;
    }

    /** A posting asked for by the test admin and approved by the second admin. */
    private CorrectionMeta meta(UUID approvalId, String fingerprint) {
        return new CorrectionMeta(approvalId, REASON, fx.adminId(), fx.approverId(), false, fingerprint);
    }

    /** The approval a posting was made under, from its header. */
    private UUID approvalOf(CorrectionResult result) {
        return jdbc.queryForObject("SELECT attendance_approval_id FROM payroll_correction WHERE id = ?", UUID.class,
                result.payrollCorrectionId());
    }

    /** The one correction of {@code originalId} a posting wrote. */
    private CorrectionRow correctionOf(Assignment a, CorrectionResult result, UUID originalId) {
        List<CorrectionRow> found = fx.corrections(a.applicationId()).stream()
                .filter(r -> r.payrollCorrectionId().equals(result.payrollCorrectionId()))
                .filter(r -> r.correctsCreditId().equals(originalId))
                .toList();
        assertThat(found).as("the posting's correction of %s", originalId).hasSize(1);
        assertThat(result.correctionCreditIds()).contains(found.get(0).credit().id());
        return found.get(0);
    }

    /** A posting's change to {@code originalId}, as it was posted. */
    private static CreditCorrection changeTo(CorrectionResult result, UUID originalId) {
        List<CreditCorrection> found = result.posted().corrections().stream()
                .filter(c -> c.originalCreditId().equals(originalId))
                .toList();
        assertThat(found).as("the change to %s", originalId).hasSize(1);
        return found.get(0);
    }

    /** A change's line for one statutory component. */
    private static StatutoryChange statutoryChange(CreditCorrection change, UUID componentId) {
        List<StatutoryChange> found = change.statutory().stream()
                .filter(s -> s.statutoryComponentId().equals(componentId))
                .toList();
        assertThat(found).as("the change's line of statutory component %s", componentId).hasSize(1);
        return found.get(0);
    }

    /**
     * Checks that both the preview and the posting refuse to correct the day (422, with {@code message}) and that
     * nothing is written: no header for the approval, no credit, no line, no anomaly, no running total.
     */
    private void assertRefusedAndNothingWritten(Assignment a, Credited day, String message) {
        PayrollIngestionRequest corrected = correctedTo(a, day, SHIFT_END);
        UUID approval = fx.correctionApproval(day.attendanceId());
        WrittenRows before = fx.writtenRows(a);

        assertThatThrownBy(() -> corrections.previewCorrection(corrected))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining(message);
        assertThatThrownBy(() -> corrections.correctDay(corrected, meta(approval, WRONG_FINGERPRINT)))
                .as("refused before any fingerprint is compared")
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining(message);

        assertThat(fx.writtenRows(a)).as("nothing written").isEqualTo(before);
        assertThat(fx.correctionHeader(approval)).isEmpty();
    }

    // ======================================================================================= the expectations

    /**
     * Checks a correction against what the day should be: each ARREARS line is the target's line less what the original
     * and the corrections posted before it hold (per pay component and Extra Pay part), each CORRECTION statutory line
     * the same per statutory row (in full: no ceiling is near in these tests), and the credit's totals are the same
     * differences, adding up as every credit's do (net = gross − worker statutory − fund), with no deductions and no
     * overtime minutes. The posted change shows exactly what was saved.
     *
     * @param target       the engine's answer for the corrected facts; {@code null} when the corrected day no longer
     *                     has this credit's type (the target is zero: a full reversal)
     * @param postedBefore the original and the corrections of it posted before this one
     */
    private void assertCorrection(CorrectionRow correction, CreditCorrection change, PayResult target,
                                  List<UUID> postedBefore) {
        CreditRow c = correction.credit();
        assertThat(arrearsOf(c.id())).as("ARREARS lines: the target less what is posted")
                .isEqualTo(earningDifference(earningsOf(target), postedEarnings(postedBefore)));
        assertThat(correctionStatutoryOf(c.id())).as("CORRECTION statutory lines: the target less what is posted")
                .isEqualTo(statutoryDifference(statutoryOf(target), postedStatutory(postedBefore)));

        List<CreditRow> posted = postedBefore.stream().map(fx::credit).toList();
        LineSums targetSums = target == null ? new LineSums(ZERO, ZERO, ZERO, ZERO) : LineSums.of(target);
        BigDecimal targetTopUp = target == null || target.minWageTopUp() == null ? ZERO : target.minWageTopUp();
        assertThat(c.type()).isEqualTo("CORRECTION");
        assertThat(c.date()).isEqualTo(posted.get(0).date());
        assertThat(c.gross()).as("gross").isEqualByComparingTo(targetSums.gross().subtract(sum(posted,
                CreditRow::gross)));
        assertThat(c.fund()).as("fund").isEqualByComparingTo(targetSums.fund().subtract(sum(posted, CreditRow::fund)));
        assertThat(c.workerStatutory()).as("worker statutory").isEqualByComparingTo(
                targetSums.workerStatutory().subtract(sum(posted, CreditRow::workerStatutory)));
        assertThat(c.companyStatutory()).as("company statutory").isEqualByComparingTo(
                targetSums.companyStatutory().subtract(sum(posted, CreditRow::companyStatutory)));
        assertThat(c.minWageTopUp()).as("minimum wage top-up").isEqualByComparingTo(
                targetTopUp.subtract(sum(posted, CreditRow::minWageTopUp)));
        assertThat(c.net()).as("net = gross − worker statutory − fund")
                .isEqualByComparingTo(c.gross().subtract(c.workerStatutory()).subtract(c.fund()));
        assertThat(c.deductions()).as("a correction takes no deductions").isEqualByComparingTo(ZERO);
        assertThat(c.overtimeMinutes()).as("a correction carries no overtime minutes").isNull();
        assertPreviewShows(change, correction);
    }

    /** The posted change shows exactly what was saved for it. */
    private void assertPreviewShows(CreditCorrection change, CorrectionRow correction) {
        CreditRow c = correction.credit();
        assertThat(change.originalCreditId()).isEqualTo(correction.correctsCreditId());
        assertThat(change.creditType()).isEqualTo(fx.credit(correction.correctsCreditId()).type());
        assertThat(change.payrollMonth()).isEqualTo(YearMonth.from(c.payrollMonth()));
        assertThat(change.status()).isEqualTo(c.status());
        assertThat(change.releaseKind()).isEqualTo(c.releaseKind());
        assertThat(change.grossChange()).isEqualByComparingTo(c.gross());
        assertThat(change.workerStatutoryChange()).isEqualByComparingTo(c.workerStatutory());
        assertThat(change.companyStatutoryChange()).isEqualByComparingTo(c.companyStatutory());
        assertThat(change.fundChange()).isEqualByComparingTo(c.fund());
        assertThat(change.minWageTopUpChange()).isEqualByComparingTo(c.minWageTopUp());
        assertThat(change.netChange()).isEqualByComparingTo(c.net());
        assertThat(earningsOf(change)).isEqualTo(arrearsOf(c.id()));
        assertThat(statutoryOf(change)).isEqualTo(correctionStatutoryOf(c.id()));
    }

    /** One earning line's key: its pay component and whether it is the component's Extra Pay part. */
    private record LineKey(UUID componentId, boolean extraPayPart) {
    }

    /** One statutory row's side and amounts, at the stored 6 decimals (so two rows compare by value). */
    private record StatutoryAmounts(String paidBy, BigDecimal base, BigDecimal amount) {

        StatutoryAmounts {
            base = scaled(base);
            amount = scaled(amount);
        }

        StatutoryAmounts plus(StatutoryAmounts other) {
            return new StatutoryAmounts(paidBy, base.add(other.base), amount.add(other.amount));
        }

        StatutoryAmounts negate() {
            return new StatutoryAmounts(paidBy, base.negate(), amount.negate());
        }

        boolean isZero() {
            return base.signum() == 0 && amount.signum() == 0;
        }
    }

    /** The target's earning lines by key ({@code null}: a zero target, no lines). */
    private static Map<LineKey, BigDecimal> earningsOf(PayResult target) {
        Map<LineKey, BigDecimal> lines = new HashMap<>();
        if (target != null) {
            target.lines().forEach(l -> lines.merge(new LineKey(l.componentId(), l.extraPayPart()), scaled(l.amount()),
                    BigDecimal::add));
        }
        return lines;
    }

    /** The earning lines of a change, by key. */
    private static Map<LineKey, BigDecimal> earningsOf(CreditCorrection change) {
        Map<LineKey, BigDecimal> lines = new HashMap<>();
        for (EarningChange e : change.earnings()) {
            lines.merge(new LineKey(e.payComponentId(), e.extraPayPart()), scaled(e.amount()), BigDecimal::add);
        }
        return lines;
    }

    /** What the given credits' earning lines hold together, by key. */
    private Map<LineKey, BigDecimal> postedEarnings(Collection<UUID> creditIds) {
        Map<LineKey, BigDecimal> lines = new HashMap<>();
        for (UUID creditId : creditIds) {
            fx.earningLines(creditId).forEach(l -> lines.merge(new LineKey(l.componentId(), l.extraPayPart()),
                    scaled(l.amount()), BigDecimal::add));
        }
        return lines;
    }

    /** A correction's earning lines by key; every one is an ARREARS line. */
    private Map<LineKey, BigDecimal> arrearsOf(UUID correctionId) {
        List<EarningLine> lines = fx.earningLines(correctionId);
        assertThat(lines).as("a correction's earning lines").allSatisfy(l ->
                assertThat(l.lineKind()).isEqualTo("ARREARS"));
        return postedEarnings(List.of(correctionId));
    }

    /** Target less posted, per key; keys whose difference is zero are left out (no line is written for them). */
    private static Map<LineKey, BigDecimal> earningDifference(Map<LineKey, BigDecimal> target,
                                                              Map<LineKey, BigDecimal> posted) {
        Set<LineKey> keys = new HashSet<>(target.keySet());
        keys.addAll(posted.keySet());
        Map<LineKey, BigDecimal> difference = new HashMap<>();
        for (LineKey key : keys) {
            BigDecimal delta = target.getOrDefault(key, ZERO).subtract(posted.getOrDefault(key, ZERO));
            if (delta.signum() != 0) {
                difference.put(key, scaled(delta));
            }
        }
        return difference;
    }

    /** The target's statutory rows by component ({@code null}: a zero target, no rows). */
    private static Map<UUID, StatutoryAmounts> statutoryOf(PayResult target) {
        Map<UUID, StatutoryAmounts> rows = new HashMap<>();
        if (target != null) {
            target.statutoryRows().forEach(r -> rows.merge(r.componentId(),
                    new StatutoryAmounts(r.paidBy().name(), r.base(), r.amount()), StatutoryAmounts::plus));
        }
        return rows;
    }

    /** The statutory lines of a change, by component (what was cut is checked on its own). */
    private static Map<UUID, StatutoryAmounts> statutoryOf(CreditCorrection change) {
        Map<UUID, StatutoryAmounts> rows = new HashMap<>();
        for (StatutoryChange s : change.statutory()) {
            rows.merge(s.statutoryComponentId(), new StatutoryAmounts(s.paidBy(), s.baseChange(), s.amountChange()),
                    StatutoryAmounts::plus);
        }
        return rows;
    }

    /** What the given credits' statutory lines hold together, by component. */
    private Map<UUID, StatutoryAmounts> postedStatutory(Collection<UUID> creditIds) {
        Map<UUID, StatutoryAmounts> rows = new HashMap<>();
        for (UUID creditId : creditIds) {
            fx.statutoryLines(creditId).forEach(l -> rows.merge(l.componentId(),
                    new StatutoryAmounts(l.paidBy(), l.base(), l.amount()), StatutoryAmounts::plus));
        }
        return rows;
    }

    /** A correction's statutory lines by component; every one is a CORRECTION line. */
    private Map<UUID, StatutoryAmounts> correctionStatutoryOf(UUID correctionId) {
        List<StatutoryLine> lines = fx.statutoryLines(correctionId);
        assertThat(lines).as("a correction's statutory lines").allSatisfy(l ->
                assertThat(l.lineKind()).isEqualTo("CORRECTION"));
        return postedStatutory(List.of(correctionId));
    }

    /**
     * Target less posted, per statutory component (who pays from the target row, else the posted one); components whose
     * base and amount both stay the same are left out (no line is written for them).
     */
    private static Map<UUID, StatutoryAmounts> statutoryDifference(Map<UUID, StatutoryAmounts> target,
                                                                   Map<UUID, StatutoryAmounts> posted) {
        Set<UUID> components = new HashSet<>(target.keySet());
        components.addAll(posted.keySet());
        Map<UUID, StatutoryAmounts> difference = new HashMap<>();
        for (UUID component : components) {
            StatutoryAmounts t = target.get(component);
            StatutoryAmounts p = posted.get(component);
            String paidBy = t != null ? t.paidBy() : p.paidBy();
            StatutoryAmounts delta = new StatutoryAmounts(paidBy,
                    (t == null ? ZERO : t.base()).subtract(p == null ? ZERO : p.base()),
                    (t == null ? ZERO : t.amount()).subtract(p == null ? ZERO : p.amount()));
            if (!delta.isZero()) {
                difference.put(component, delta);
            }
        }
        return difference;
    }

    /** The statutory rows without one component's (all but the capped Employee PF's, say). */
    private static Map<UUID, StatutoryAmounts> allBut(Map<UUID, StatutoryAmounts> rows, UUID componentId) {
        Map<UUID, StatutoryAmounts> rest = new HashMap<>(rows);
        rest.remove(componentId);
        return rest;
    }

    /** What the statutory rows one side pays ({@code WORKER} or {@code COMPANY}) add up to. */
    private static BigDecimal totalPaidBy(Map<UUID, StatutoryAmounts> rows, String paidBy) {
        return rows.values().stream().filter(r -> r.paidBy().equals(paidBy)).map(StatutoryAmounts::amount)
                .reduce(ZERO, BigDecimal::add);
    }

    private static Map<LineKey, BigDecimal> negated(Map<LineKey, BigDecimal> lines) {
        return lines.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().negate()));
    }

    private static Map<UUID, StatutoryAmounts> negatedStatutory(Map<UUID, StatutoryAmounts> rows) {
        return rows.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().negate()));
    }

    private static Map<LineKey, BigDecimal> nonZero(Map<LineKey, BigDecimal> lines) {
        return lines.entrySet().stream().filter(e -> e.getValue().signum() != 0)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static Map<UUID, StatutoryAmounts> nonZeroStatutory(Map<UUID, StatutoryAmounts> rows) {
        return rows.entrySet().stream().filter(e -> !e.getValue().isZero())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** The statutory component of the one line with a monthly wage ceiling (Employee PF) among a credit's lines. */
    private static UUID cappedComponent(List<StatutoryLine> lines) {
        List<UUID> capped = lines.stream().filter(StatutoryLine::capped).map(StatutoryLine::componentId).distinct()
                .toList();
        assertThat(capped).as("one statutory row with a wage ceiling (Employee PF)").hasSize(1);
        return capped.get(0);
    }

    /** A credit's one line of a statutory component. */
    private static StatutoryLine lineOf(List<StatutoryLine> lines, UUID componentId) {
        List<StatutoryLine> found = lines.stream().filter(l -> l.componentId().equals(componentId)).toList();
        assertThat(found).as("one line of statutory component %s", componentId).hasSize(1);
        return found.get(0);
    }

    /** An amount a correction's snapshot records per capped component (its {@code field} map), e.g. limitedChange. */
    private BigDecimal snapshotAmount(CorrectionRow correction, String field, UUID componentId) {
        String value = fx.snapshotValue(correction.credit().id(), field, componentId.toString())
                .orElseThrow(() -> new AssertionError("The correction's snapshot has no " + field + " for "
                        + componentId));
        return new BigDecimal(value);
    }

    /** How many deduction lines a credit has. */
    private int deductionLines(UUID creditId) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_credit_deduction WHERE payroll_credit_id = ?",
                Integer.class, creditId);
        return count == null ? 0 : count;
    }

    /** What a credit's deduction lines add up to. */
    private BigDecimal deductionTotal(UUID creditId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM payroll_credit_deduction "
                + "WHERE payroll_credit_id = ?", BigDecimal.class, creditId);
    }

    /** How many of the company's credits paid in {@code payrollMonth} are still PENDING. */
    private int pendingIn(UUID companyId, LocalDate payrollMonth) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_credit WHERE company_id = ? "
                + "AND payroll_month = ? AND status = 'PENDING'", Integer.class, companyId, payrollMonth);
        return count == null ? 0 : count;
    }

    /** An amount at the stored 6 decimals. */
    private static BigDecimal scaled(BigDecimal amount) {
        return amount.setScale(6, RoundingMode.HALF_UP);
    }
}
