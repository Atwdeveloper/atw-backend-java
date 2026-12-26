package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote.StatutoryVersionUsed;
import in.anytimework.atwbackend.payroll.credit.application.ArrearsCalculator.ArrearsLine;
import in.anytimework.atwbackend.payroll.credit.application.ArrearsCalculator.NotAutomatic;
import in.anytimework.atwbackend.payroll.credit.application.ArrearsCalculator.Outcome;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.StatutoryDelta;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison;
import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison.RateChange;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ArrearsCalculator}: the arrears a late government notice gives ONE original credit (payroll redesign step
 * 2a-3; plan §18 AS-22, AT-1 to AT-3, Example 9). Arrears are the base the day already used × (new rate − old rate) ÷
 * 100, where the base and the posted amount are summed over the credit and its corrections so far, and the old rate is
 * the one the day was last priced under. Only a plain row (its amount is exactly base × rate) gets them; a capped,
 * moved or cut row is flagged for staff, and a notice that changes more than rates flags the whole credit.
 *
 * <p>Plain Java: the statutory lines are built with the entity's own factories, exactly as the credit writer and the
 * correction engine save them. The fixture is a credit with Employee ESIC (0.75%, worker) and the EPF rows, priced
 * under EPF and ESIC versions older than the notices.</p>
 */
class ArrearsCalculatorTest {

    /** The day the notice was saved in India: the date its arrears notes name. */
    private static final LocalDate SAVED_ON = LocalDate.of(2026, 5, 20);
    private static final LocalDate NOTICE_FROM = LocalDate.of(2026, 4, 1);

    private static final UUID ORIGINAL = id("original credit");
    private static final UUID FACT_CORRECTION = id("fact correction credit");
    private static final UUID FIRST_ARREARS = id("first notice's arrears credit");

    private static final UUID EPF = id("category EPF");
    private static final UUID ESIC = id("category ESIC");
    private static final UUID EMPLOYEE_ESIC = id("Employee ESIC");
    private static final UUID EMPLOYEE_PF = id("Employee PF");
    private static final UUID EMPLOYER_EPS = id("Employer EPS");
    private static final UUID EDLI = id("EDLI");

    private static final StatutoryVersionUsed EPF_VERSION = new StatutoryVersionUsed(EPF, "EPF", "EPF",
            id("EPF version of April 2025"), LocalDate.of(2025, 4, 1));
    private static final StatutoryVersionUsed ESIC_VERSION = new StatutoryVersionUsed(ESIC, "ESIC", "ESIC",
            id("ESIC version of October 2025"), LocalDate.of(2025, 10, 1));
    /** The versions the credit's day was last priced under (plan §18 AT-1). */
    private static final List<StatutoryVersionUsed> LAST_PRICED = List.of(EPF_VERSION, ESIC_VERSION);
    private static final StatutoryVersionUsed ESIC_NOTICE = new StatutoryVersionUsed(ESIC, "ESIC", "ESIC",
            id("ESIC late notice from April 2026"), NOTICE_FROM);
    private static final StatutoryVersionUsed EPF_NOTICE = new StatutoryVersionUsed(EPF, "EPF", "EPF",
            id("EPF late notice from April 2026"), NOTICE_FROM);

    private static final String EXAMPLE_9_NOTE = "Arrears: ₹10,000.00 × (1.00% − 0.75%), late government notice of"
            + " 20-May-2026";

    // =================================================================================================================
    // A plain row gets base × (new rate − old rate) ÷ 100
    // =================================================================================================================

    /**
     * Plan Example 9: an April Employee ESIC base of ₹10,000, 0.75% → 1%, gives ₹25.00. The line pays no new wages
     * (base change 0), the worker pays it (the notice's Paid by), its note gives the working, and the arrears
     * correction is priced under the versions the credit was last priced under with the notice in place of ESIC's.
     */
    @Test
    void example9_anEmployeeEsicBaseOf10000_from075To1Percent_givesArrearsOf25() {
        Outcome outcome = esicNotice(List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", "75")),
                ratesOnly(esic("0.7500", "1.0000")));

        assertThat(outcome.notAutomatic()).isEmpty();
        assertThat(outcome.lines()).containsExactly(new ArrearsLine(
                new StatutoryDelta(EMPLOYEE_ESIC, PaidBy.WORKER, money("0"), money("25"), money("0")),
                EXAMPLE_9_NOTE));
        assertThat(outcome.deltas()).containsExactly(outcome.lines().getFirst().delta());
        assertThat(outcome.targetVersions()).containsExactly(EPF_VERSION, ESIC_NOTICE);
    }

    /** A rate that went down gives negative arrears (a refund), with the working the other way round. */
    @Test
    void aRateThatWentDown_givesNegativeArrears() {
        Outcome outcome = esicNotice(List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", "100")),
                ratesOnly(esic("1.0000", "0.7500")));

        assertThat(outcome.notAutomatic()).isEmpty();
        assertThat(outcome.lines()).containsExactly(new ArrearsLine(
                new StatutoryDelta(EMPLOYEE_ESIC, PaidBy.WORKER, money("0"), money("-25"), money("0")),
                "Arrears: ₹10,000.00 × (0.75% − 1.00%), late government notice of 20-May-2026"));
    }

    /**
     * The base is the row's base summed over the credit and its corrections: a day first paid for ₹6,000 and corrected
     * by +₹4,000 used ₹10,000, so it gets Example 9's ₹25.00, and the note names the summed base.
     */
    @Test
    void aFactCorrectedChain_getsArrearsOnItsSummedBase() {
        Outcome outcome = esicNotice(List.of(
                        calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "6000", "45"),
                        correctionLine(EMPLOYEE_ESIC, PaidBy.WORKER, "4000", "30")),
                ratesOnly(esic("0.7500", "1.0000")));

        assertThat(outcome.notAutomatic()).isEmpty();
        assertThat(outcome.lines()).extracting(ArrearsLine::delta).extracting(StatutoryDelta::effectiveDelta)
                .containsExactly(money("25"));
        assertThat(outcome.lines().getFirst().note()).isEqualTo(EXAMPLE_9_NOTE);
    }

    /**
     * Two notices in a row (plan §18 AT-1): after the first notice's arrears (an ARREARS line of +₹25.00, base 0) the
     * day was last priced at 1%, and its lines add up to ₹10,000 × 1% = ₹100.00 only with the arrears' amount counted.
     * The second notice, 1% → 1.25%, gives ₹25.00 more on the same ₹10,000 (an arrears line adds no base).
     */
    @Test
    void twoNoticesInARow_countThePostedArrearsInTheAmountButNotInTheBase() {
        StatutoryVersionUsed firstNotice = ESIC_NOTICE;
        StatutoryVersionUsed secondNotice = new StatutoryVersionUsed(ESIC, "ESIC", "ESIC",
                id("ESIC late notice from July 2026"), LocalDate.of(2026, 7, 1));

        Outcome outcome = ArrearsCalculator.forOriginal(List.of(
                        calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", "75"),
                        arrearsLine(EMPLOYEE_ESIC, PaidBy.WORKER, "25")),
                Map.of(), List.of(EPF_VERSION, firstNotice), ratesOnly(esic("1.0000", "1.2500")), secondNotice,
                SAVED_ON);

        assertThat(outcome.notAutomatic()).isEmpty();
        assertThat(outcome.lines()).containsExactly(new ArrearsLine(
                new StatutoryDelta(EMPLOYEE_ESIC, PaidBy.WORKER, money("0"), money("25"), money("0")),
                "Arrears: ₹10,000.00 × (1.25% − 1.00%), late government notice of 20-May-2026"));
        assertThat(outcome.targetVersions()).containsExactly(EPF_VERSION, secondNotice);
    }

    /**
     * The chain after a first notice's arrears and a fact correction priced at the notice's rate (₹6,000 at 0.75%,
     * ₹15.00 of arrears, then +₹4,000 at 1%) still adds up to its summed base × 1%, so the second notice gives its
     * arrears on ₹10,000.
     */
    @Test
    void aChainWithArrearsAndALaterFactCorrection_stillAddsUp_andGetsArrearsOnItsSummedBase() {
        Outcome outcome = ArrearsCalculator.forOriginal(List.of(
                        calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "6000", "45"),
                        arrearsLine(EMPLOYEE_ESIC, PaidBy.WORKER, "15"),
                        correctionLine(EMPLOYEE_ESIC, PaidBy.WORKER, "4000", "40")),
                Map.of(), List.of(EPF_VERSION, ESIC_NOTICE), ratesOnly(esic("1.0000", "1.2500")),
                new StatutoryVersionUsed(ESIC, "ESIC", "ESIC", id("ESIC late notice from July 2026"),
                        LocalDate.of(2026, 7, 1)), SAVED_ON);

        assertThat(outcome.notAutomatic()).isEmpty();
        assertThat(outcome.deltas()).extracting(StatutoryDelta::effectiveDelta).containsExactly(money("25"));
    }

    /**
     * A credit whose lines don't add up to the rate it was last priced at gets no automatic arrears for that row: here
     * the first notice's arrears are missing from the chain, so ₹75.00 isn't ₹10,000 × 1%.
     */
    @Test
    void aChainThatDoesntAddUpToTheLastPricedRate_isNotAutomaticForThatRow() {
        Outcome outcome = ArrearsCalculator.forOriginal(
                List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", "75")),
                Map.of(), List.of(EPF_VERSION, ESIC_NOTICE), ratesOnly(esic("1.0000", "1.2500")),
                new StatutoryVersionUsed(ESIC, "ESIC", "ESIC", id("ESIC late notice from July 2026"),
                        LocalDate.of(2026, 7, 1)), SAVED_ON);

        assertThat(outcome.lines()).isEmpty();
        assertThat(outcome.notAutomatic()).containsExactly(NotAutomatic.row(EMPLOYEE_ESIC, "Employee ESIC"));
    }

    /** The parts a monthly ceiling cut earlier (never deducted) go with the row's line, for the AS-20 ceiling cut. */
    @Test
    void theRowsLimitedPartSoFar_goesWithItsLine() {
        Outcome outcome = ArrearsCalculator.forOriginal(
                List.of(calculated(EMPLOYEE_PF, PaidBy.WORKER, "10000", "1200")),
                Map.of(EMPLOYEE_PF, new BigDecimal("0.5"), EMPLOYEE_ESIC, new BigDecimal("99")), LAST_PRICED,
                ratesOnly(new RateChange(EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, id("EPF 12%"), id("EPF 13%"),
                        new BigDecimal("12"), new BigDecimal("13"))),
                EPF_NOTICE, SAVED_ON);

        assertThat(outcome.lines()).extracting(ArrearsLine::delta).containsExactly(
                new StatutoryDelta(EMPLOYEE_PF, PaidBy.WORKER, money("0"), money("100"), money("0.5")));
    }

    /**
     * The lines come by component, its id as text (as a correction's rows are, and as PostgreSQL orders uuids), not in
     * the notice's order and not by {@link UUID#compareTo}, which compares signed numbers and would put "8…" first.
     */
    @Test
    void theLines_comeByComponentIdAsText() {
        UUID eightFirst = UUID.fromString("80000000-0000-0000-0000-000000000001");
        UUID oneFirst = UUID.fromString("10000000-0000-0000-0000-000000000002");

        Outcome outcome = esicNotice(List.of(
                        calculated(eightFirst, PaidBy.WORKER, "10000", "75"),
                        calculated(oneFirst, PaidBy.COMPANY, "10000", "325")),
                ratesOnly(
                        new RateChange(eightFirst, "Employee ESIC", PaidBy.WORKER, id("a"), id("b"),
                                new BigDecimal("0.75"), new BigDecimal("1")),
                        new RateChange(oneFirst, "Employer ESIC", PaidBy.COMPANY, id("c"), id("d"),
                                new BigDecimal("3.25"), new BigDecimal("3.5"))));

        assertThat(eightFirst.compareTo(oneFirst)).as("UUID order puts 8… first").isNegative();
        assertThat(outcome.deltas()).extracting(StatutoryDelta::statutoryComponentId)
                .containsExactly(oneFirst, eightFirst);
    }

    // =================================================================================================================
    // Plain within PLAIN_TOLERANCE (plan §18 AT-2)
    // =================================================================================================================

    /** ₹0.0001 either side of base × rate is still a plain line (the room 6-decimal rounding leaves); more isn't. */
    @Test
    void plain_allowsExactlyTheToleranceEitherSide_andNotOneMillionthMore() {
        BigDecimal base = new BigDecimal("10000");
        BigDecimal rate = new BigDecimal("0.75");

        assertThat(ArrearsCalculator.PLAIN_TOLERANCE).isEqualByComparingTo("0.0001");
        assertThat(ArrearsCalculator.plain(base, new BigDecimal("75"), rate)).isTrue();
        assertThat(ArrearsCalculator.plain(base, new BigDecimal("75.0001"), rate)).isTrue();
        assertThat(ArrearsCalculator.plain(base, new BigDecimal("74.9999"), rate)).isTrue();
        assertThat(ArrearsCalculator.plain(base, new BigDecimal("75.000101"), rate)).isFalse();
        assertThat(ArrearsCalculator.plain(base, new BigDecimal("74.999899"), rate)).isFalse();
    }

    /**
     * Just inside the tolerance the row gets its arrears, worked out on the base (the amount's last digit changes
     * nothing); just outside it is flagged instead.
     */
    @Test
    void justInsideTheTolerance_getsArrears_justOutside_isNotAutomatic() {
        for (String amount : List.of("75.0001", "74.9999")) {
            Outcome inside = esicNotice(List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", amount)),
                    ratesOnly(esic("0.7500", "1.0000")));
            assertThat(inside.notAutomatic()).as("amount %s", amount).isEmpty();
            assertThat(inside.deltas()).as("amount %s", amount).extracting(StatutoryDelta::effectiveDelta)
                    .containsExactly(money("25"));
        }
        for (String amount : List.of("75.000101", "74.999899")) {
            Outcome outside = esicNotice(List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", amount)),
                    ratesOnly(esic("0.7500", "1.0000")));
            assertThat(outside.lines()).as("amount %s", amount).isEmpty();
            assertThat(outside.notAutomatic()).as("amount %s", amount)
                    .containsExactly(NotAutomatic.row(EMPLOYEE_ESIC, "Employee ESIC"));
        }
    }

    // =================================================================================================================
    // Rows and credits that get no automatic arrears
    // =================================================================================================================

    /**
     * A row a monthly wage ceiling capped (Employee PF: ₹20,000 × 12% = ₹2,400, but only ₹1,800 was deducted) and a
     * row an age rule moved (Employer EPS of a worker over 58: ₹0, moved to Employer EPF) aren't plain: each is flagged
     * in the notice's order, and the credit gets no arrears at all, not even on its plain EDLI row (plan §18 AT-2: all
     * of a credit or none, so a later correction priced under the notice can't pay the flagged rows on top of the hand
     * settlement).
     */
    @Test
    void aCappedRowAndAMovedRow_flagTheCredit_andNoRowOfItGetsArrears_notEvenAPlainOne() {
        Outcome outcome = ArrearsCalculator.forOriginal(List.of(
                        calculated(EMPLOYEE_PF, PaidBy.WORKER, "20000", "1800"),
                        calculated(EMPLOYER_EPS, PaidBy.COMPANY, "20000", "0"),
                        calculated(EDLI, PaidBy.COMPANY, "20000", "100")),
                Map.of(), LAST_PRICED, ratesOnly(
                        new RateChange(EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, id("PF 12"), id("PF 10"),
                                new BigDecimal("12"), new BigDecimal("10")),
                        new RateChange(EMPLOYER_EPS, "Employer EPS", PaidBy.COMPANY, id("EPS 8.33"), id("EPS 8.5"),
                                new BigDecimal("8.33"), new BigDecimal("8.5")),
                        new RateChange(EDLI, "EDLI", PaidBy.COMPANY, id("EDLI 0.5"), id("EDLI 0.75"),
                                new BigDecimal("0.5"), new BigDecimal("0.75"))),
                EPF_NOTICE, SAVED_ON);

        assertThat(outcome.lines()).isEmpty();
        assertThat(outcome.deltas()).isEmpty();
        assertThat(outcome.notAutomatic()).containsExactly(
                NotAutomatic.row(EMPLOYEE_PF, "Employee PF"),
                NotAutomatic.row(EMPLOYER_EPS, "Employer EPS"));
        assertThat(outcome.notAutomatic()).noneMatch(NotAutomatic::wholeCredit);
        assertThat(outcome.targetVersions()).containsExactly(EPF_NOTICE, ESIC_VERSION);
    }

    /**
     * A credit whose last-priced version differs from the notice by more than rates gets no arrears at all, even on a
     * plain row whose rate changes: the whole credit is flagged with the reasons (plan §18 AS-22).
     */
    @Test
    void aNoticeThatIsntOnlyARateChange_flagsTheWholeCredit_withItsReasons() {
        LateNoticeComparison.Result moreThanRates = new LateNoticeComparison.Result(false,
                List.of("the wage ceiling of Employee PF changed"),
                List.of(new RateChange(EDLI, "EDLI", PaidBy.COMPANY, id("EDLI 0.5"), id("EDLI 0.75"),
                        new BigDecimal("0.5"), new BigDecimal("0.75"))));

        Outcome outcome = ArrearsCalculator.forOriginal(List.of(calculated(EDLI, PaidBy.COMPANY, "20000", "100")),
                Map.of(), LAST_PRICED, moreThanRates, EPF_NOTICE, SAVED_ON);

        assertThat(outcome.lines()).isEmpty();
        assertThat(outcome.notAutomatic()).containsExactly(
                NotAutomatic.moreThanRates(List.of("the wage ceiling of Employee PF changed")));
        assertThat(outcome.notAutomatic().getFirst().wholeCredit()).isTrue();
        assertThat(outcome.targetVersions()).containsExactly(EPF_NOTICE, ESIC_VERSION);
    }

    /** A rate the comparison couldn't give (none on one side) can't be worked with: that row is flagged. */
    @Test
    void aRowWithoutAnOldOrANewRate_isNotAutomatic() {
        for (RateChange change : List.of(esic(null, "1.0000"), esic("0.7500", null))) {
            Outcome outcome = esicNotice(List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", "75")),
                    ratesOnly(change));

            assertThat(outcome.lines()).as("%s", change).isEmpty();
            assertThat(outcome.notAutomatic()).as("%s", change)
                    .containsExactly(NotAutomatic.row(EMPLOYEE_ESIC, "Employee ESIC"));
        }
    }

    // =================================================================================================================
    // Nothing to post
    // =================================================================================================================

    /**
     * No line for the row (the worker wasn't eligible for ESIC) and a chain that took the base back to nothing (a
     * correction removed the day) give neither arrears nor a flag; nor does a line of another category than the
     * notice's, whatever it holds.
     */
    @Test
    void noLineForTheRow_orABaseTakenBackToNothing_givesNothing() {
        List<List<PayrollCreditStatutory>> chains = List.of(
                List.of(calculated(EMPLOYEE_PF, PaidBy.WORKER, "20000", "1800")),
                List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", "75"),
                        correctionLine(EMPLOYEE_ESIC, PaidBy.WORKER, "-10000", "-75")),
                List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", "75"),
                        arrearsLine(EMPLOYEE_ESIC, PaidBy.WORKER, "25"),
                        correctionLine(EMPLOYEE_ESIC, PaidBy.WORKER, "-10000", "-100")));

        for (List<PayrollCreditStatutory> chain : chains) {
            Outcome outcome = esicNotice(chain, ratesOnly(esic("0.7500", "1.0000")));

            assertThat(outcome.lines()).as("chain of %s line(s)", chain.size()).isEmpty();
            assertThat(outcome.notAutomatic()).as("chain of %s line(s)", chain.size()).isEmpty();
            assertThat(outcome.targetVersions()).containsExactly(EPF_VERSION, ESIC_NOTICE);
        }
    }

    /**
     * Arrears that round to ₹0.000000 (a base of ₹0.01, 0.75% → 0.7501%) post no line: an arrears line is never zero.
     * With no rate change at all (a re-run after the arrears moved the day to the notice) there is nothing either.
     */
    @Test
    void arrearsThatRoundToZero_orNoRateChange_postNothing() {
        Outcome tiny = esicNotice(List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "0.01", "0.000075")),
                ratesOnly(esic("0.7500", "0.7501")));
        Outcome none = esicNotice(List.of(calculated(EMPLOYEE_ESIC, PaidBy.WORKER, "10000", "75")), ratesOnly());

        for (Outcome outcome : List.of(tiny, none)) {
            assertThat(outcome.lines()).isEmpty();
            assertThat(outcome.notAutomatic()).isEmpty();
        }
    }

    // =================================================================================================================
    // The versions the arrears correction is priced under (plan §18 AT-1)
    // =================================================================================================================

    /** The notice takes its category's place, in the same order; the other categories' versions stay. */
    @Test
    void withNotice_putsTheNoticeInItsCategorysPlace_inTheSameOrder() {
        assertThat(ArrearsCalculator.withNotice(List.of(EPF_VERSION, ESIC_VERSION), ESIC_NOTICE))
                .containsExactly(EPF_VERSION, ESIC_NOTICE);
        assertThat(ArrearsCalculator.withNotice(List.of(ESIC_VERSION, EPF_VERSION), ESIC_NOTICE))
                .containsExactly(ESIC_NOTICE, EPF_VERSION);
    }

    /**
     * A notice whose category isn't among the versions the credit was last priced under gives it no arrears: refused
     * (the candidate days never offer such a credit), also before a comparison that isn't only rates is looked at.
     */
    @Test
    void withNotice_refusesANoticeOfACategoryTheCreditWasntPricedUnder() {
        String refusal = "Category " + ESIC + " isn't among the versions the credit was last priced under, so the"
                + " notice gives it no arrears";

        assertThatThrownBy(() -> ArrearsCalculator.withNotice(List.of(EPF_VERSION), ESIC_NOTICE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(refusal);
        assertThatThrownBy(() -> ArrearsCalculator.forOriginal(List.of(), Map.of(), List.of(EPF_VERSION),
                new LateNoticeComparison.Result(false, List.of("the 50% rule changed"), List.of()), ESIC_NOTICE,
                SAVED_ON))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(refusal);
        assertThatThrownBy(() -> ArrearsCalculator.withNotice(null, ESIC_NOTICE))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("lastPricedVersions");
        assertThatThrownBy(() -> ArrearsCalculator.withNotice(LAST_PRICED, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("noticeVersion");
    }

    // =================================================================================================================
    // Texts
    // =================================================================================================================

    /** The anomaly's details for one, two and three rows that aren't plain lines (§9 of the brief). */
    @Test
    void notAutomaticDetails_namesTheRowsThatArentPlain() {
        String start = "The late government notice of 20-May-2026 for EPF (from 01-Apr-2026) changes rates, but this"
                + " credit's ";
        String end = " capped at a ceiling, moved at an age or cut by an earlier correction, so no arrears were worked"
                + " out automatically for any of this credit's rows: settle them by hand.";
        NotAutomatic pf = NotAutomatic.row(EMPLOYEE_PF, "Employee PF");
        NotAutomatic eps = NotAutomatic.row(EMPLOYER_EPS, "Employer EPS");
        NotAutomatic edli = NotAutomatic.row(EDLI, "EDLI");

        assertThat(ArrearsCalculator.notAutomaticDetails(List.of(pf), "EPF", NOTICE_FROM, SAVED_ON))
                .isEqualTo(start + "Employee PF was" + end);
        assertThat(ArrearsCalculator.notAutomaticDetails(List.of(pf, eps), "EPF", NOTICE_FROM, SAVED_ON))
                .isEqualTo(start + "Employee PF and Employer EPS were" + end);
        assertThat(ArrearsCalculator.notAutomaticDetails(List.of(pf, eps, edli), "EPF", NOTICE_FROM, SAVED_ON))
                .isEqualTo(start + "Employee PF, Employer EPS and EDLI were" + end);
    }

    /** For a whole credit (more than rates), the details give the reasons instead, whatever else is listed. */
    @Test
    void notAutomaticDetails_ofAWholeCredit_givesTheReasons() {
        NotAutomatic whole = NotAutomatic.moreThanRates(List.of("the wage ceiling of Employee PF changed",
                "EDLI was switched off"));
        String expected = "The late government notice of 20-May-2026 for EPF (from 01-Apr-2026) changes more than"
                + " rates for this credit (the wage ceiling of Employee PF changed; EDLI was switched off), so its"
                + " arrears weren't worked out automatically: settle them by hand.";

        assertThat(ArrearsCalculator.notAutomaticDetails(List.of(whole), "EPF", NOTICE_FROM, SAVED_ON))
                .isEqualTo(expected);
        assertThat(ArrearsCalculator.notAutomaticDetails(List.of(NotAutomatic.row(EDLI, "EDLI"), whole), "EPF",
                NOTICE_FROM, SAVED_ON)).isEqualTo(expected);
        assertThatThrownBy(() -> ArrearsCalculator.notAutomaticDetails(List.of(), "EPF", NOTICE_FROM, SAVED_ON))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A credit is flagged for at least one row");
    }

    /**
     * A credit whose saved calculation can't be read (or doesn't match its lines) is flagged as a whole with its own
     * text, whatever else is listed: every pass would fail on it again (plan §18 AT-2).
     */
    @Test
    void notAutomaticDetails_ofACreditThatCantBeRead_saysSo() {
        String expected = "The late government notice of 20-May-2026 for EPF (from 01-Apr-2026) can't be applied to this"
                + " credit automatically: its saved calculation can't be read or doesn't match its statutory lines, so"
                + " its arrears weren't worked out: settle them by hand.";

        assertThat(ArrearsCalculator.notAutomaticDetails(List.of(NotAutomatic.unreadable()), "EPF", NOTICE_FROM,
                SAVED_ON)).isEqualTo(expected);
        assertThat(ArrearsCalculator.notAutomaticDetails(List.of(NotAutomatic.row(EDLI, "EDLI"),
                NotAutomatic.moreThanRates(List.of("EDLI was switched off")), NotAutomatic.unreadable()), "EPF",
                NOTICE_FROM, SAVED_ON)).isEqualTo(expected);
    }

    /** A flagged row always names its row; only a whole credit has none. */
    @Test
    void aFlaggedRow_needsItsComponent() {
        assertThatThrownBy(() -> NotAutomatic.row(null, "Employee PF"))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("componentId");
        assertThat(NotAutomatic.row(EDLI, "EDLI").wholeCredit()).isFalse();
        assertThat(NotAutomatic.row(EDLI, "EDLI").kind()).isEqualTo(NotAutomatic.Kind.ROW);
        assertThat(NotAutomatic.moreThanRates(List.of("the 50% rule changed")).wholeCredit()).isTrue();
        assertThat(NotAutomatic.unreadable().wholeCredit()).isTrue();
        assertThat(NotAutomatic.unreadable().componentId()).isNull();
        assertThat(NotAutomatic.unreadable().reasons()).isEmpty();
    }

    /** The note writes a rate exactly as the save warning does (at least 2 decimals, more only when it has them). */
    @Test
    void ratePercent_isTheSaveWarningsRate() {
        for (String rate : List.of("1", "0.7500", "0.1250", "12", "3.67")) {
            assertThat(ArrearsCalculator.ratePercent(new BigDecimal(rate)))
                    .isEqualTo(StatutoryFormat.ratePercent(new BigDecimal(rate)));
        }
        assertThat(ArrearsCalculator.ratePercent(new BigDecimal("0.1250"))).isEqualTo("0.125%");
        assertThat(ArrearsCalculator.note(new BigDecimal("1234567.5"), esic("0.75", "1"), SAVED_ON))
                .isEqualTo("Arrears: ₹12,34,567.50 × (1.00% − 0.75%), late government notice of 20-May-2026");
    }

    /**
     * The notice's texts name the day it was saved in India: a save at 00:30 IST on 20 May (19 May, 19:00 UTC) is the
     * 20th, one at 23:59:59 IST is still the 19th.
     */
    @Test
    void savedOn_isTheDayInIndia() {
        assertThat(ArrearsCalculator.savedOn(savedAt(Instant.parse("2026-05-19T19:00:00Z"))))
                .isEqualTo(LocalDate.of(2026, 5, 20));
        assertThat(ArrearsCalculator.savedOn(savedAt(Instant.parse("2026-05-19T18:30:00Z"))))
                .isEqualTo(LocalDate.of(2026, 5, 20));
        assertThat(ArrearsCalculator.savedOn(savedAt(Instant.parse("2026-05-19T18:29:59Z"))))
                .isEqualTo(LocalDate.of(2026, 5, 19));
        assertThatThrownBy(() -> ArrearsCalculator.savedOn(savedAt(null)))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("createdAt");
    }

    // =================================================================================================================
    // Fixtures
    // =================================================================================================================

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("arrears-calculator-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** {@code value} at the 6 decimals of a saved line and of every delta the calculator returns. */
    private static BigDecimal money(String value) {
        return new BigDecimal(value).setScale(6);
    }

    /** The original's line as the credit writer saves it (CALCULATED), on the rate row of the last-priced version. */
    private static PayrollCreditStatutory calculated(UUID componentId, PaidBy paidBy, String base, String amount) {
        return new PayrollCreditStatutory(ORIGINAL, componentId, id("old rate row of " + componentId), paidBy,
                new BigDecimal(base), new BigDecimal(amount), null);
    }

    /** A fact correction's line (CORRECTION): the change of base and amount, either sign. */
    private static PayrollCreditStatutory correctionLine(UUID componentId, PaidBy paidBy, String base,
                                                         String amount) {
        return PayrollCreditStatutory.correction(FACT_CORRECTION, componentId, id("old rate row of " + componentId),
                paidBy, new BigDecimal(base), new BigDecimal(amount), null);
    }

    /** An earlier notice's arrears line (ARREARS): its amount, base 0. */
    private static PayrollCreditStatutory arrearsLine(UUID componentId, PaidBy paidBy, String amount) {
        return PayrollCreditStatutory.arrears(FIRST_ARREARS, componentId, id("first notice's rate row of "
                + componentId), paidBy, new BigDecimal(amount), "Arrears of the first notice");
    }

    /** Employee ESIC's rate change, old → new ({@code null} for a missing rate). */
    private static RateChange esic(String oldRate, String newRate) {
        return new RateChange(EMPLOYEE_ESIC, "Employee ESIC", PaidBy.WORKER, id("Employee ESIC old rate row"),
                id("Employee ESIC notice rate row"), oldRate == null ? null : new BigDecimal(oldRate),
                newRate == null ? null : new BigDecimal(newRate));
    }

    private static LateNoticeComparison.Result ratesOnly(RateChange... changes) {
        return new LateNoticeComparison.Result(true, List.of(), List.of(changes));
    }

    /** The arrears of the ESIC notice for a credit last priced under {@link #LAST_PRICED}, nothing capped so far. */
    private static Outcome esicNotice(List<PayrollCreditStatutory> chain, LateNoticeComparison.Result comparison) {
        return ArrearsCalculator.forOriginal(chain, Map.of(), LAST_PRICED, comparison, ESIC_NOTICE, SAVED_ON);
    }

    /** A saved ESIC notice saved at {@code createdAt}. */
    private static StatutoryVersionView savedAt(Instant createdAt) {
        return new StatutoryVersionView(id("ESIC notice"), NOTICE_FROM, StatutoryVersionStatus.ACTIVE, true,
                EligibilityRule.WAGE_LIMIT, new BigDecimal("21000"), EligibilityPeriod.HALF_YEAR, false, true,
                "ESIC notification", createdAt, null, List.of());
    }
}
