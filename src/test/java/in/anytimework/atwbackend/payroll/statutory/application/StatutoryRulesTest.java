package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The statutory rule checker (plan §11 "Statutory: change from a date"), as plain Java - no Spring, no database.
 * The fixture is the seeded EPF category: Employee PF (worker, 12%, ceiling ₹15,000), Employer EPF, Employer EPS
 * (moves to Employer EPF at 58), EDLI and Admin Charges.
 */
class StatutoryRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);
    private static final LocalDate FIRST_VERSION = LocalDate.of(2026, 1, 1);
    private static final LocalDate FUTURE = LocalDate.of(2027, 4, 1);

    private static final UUID EE_PF = UUID.randomUUID();
    private static final UUID ER_EPF = UUID.randomUUID();
    private static final UUID ER_EPS = UUID.randomUUID();
    private static final UUID EDLI = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();

    private static StatutorySnapshot.Row row(UUID id, String name, PaidBy paidBy, String rate) {
        return new StatutorySnapshot.Row(id, name, paidBy, "Report " + name, true, new BigDecimal(rate), null, null, null,
                StatutoryRounding.UP);
    }

    private static List<StatutorySnapshot.Row> epfRows() {
        return List.of(
                new StatutorySnapshot.Row(EE_PF, "Employee PF", PaidBy.WORKER, "ECR: employee share", true,
                        new BigDecimal("12"), new BigDecimal("15000"), null, null, StatutoryRounding.UP),
                row(ER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67"),
                new StatutorySnapshot.Row(ER_EPS, "Employer EPS", PaidBy.COMPANY, "ECR: EPS", true,
                        new BigDecimal("8.33"), null, 58, ER_EPF, StatutoryRounding.UP),
                row(EDLI, "EDLI", PaidBy.COMPANY, "0.5"),
                row(ADMIN, "Admin Charges", PaidBy.COMPANY, "0.5"));
    }

    private static StatutorySnapshot epf(List<StatutorySnapshot.Row> rows) {
        return new StatutorySnapshot(true, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, true, rows);
    }

    private static StatutoryProposal proposal(LocalDate date, boolean lateNotice, StatutorySnapshot snapshot) {
        return new StatutoryProposal(date, lateNotice, "EPFO notification", snapshot);
    }

    /** The EPF rows with one row replaced. */
    private static List<StatutorySnapshot.Row> epfWith(UUID id, UnaryOperator<StatutorySnapshot.Row> change) {
        List<StatutorySnapshot.Row> rows = new ArrayList<>();
        for (StatutorySnapshot.Row r : epfRows()) {
            rows.add(r.componentId().equals(id) ? change.apply(r) : r);
        }
        return rows;
    }

    private static StatutorySnapshot.Row withRate(StatutorySnapshot.Row r, String rate) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                new BigDecimal(rate), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row withActive(StatutorySnapshot.Row r, boolean active) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), active,
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row withName(StatutorySnapshot.Row r, String name) {
        return new StatutorySnapshot.Row(r.componentId(), name, r.paidBy(), r.reportField(), r.active(),
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row withPaidBy(StatutorySnapshot.Row r, PaidBy paidBy) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), paidBy, r.reportField(), r.active(),
                r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    private static StatutorySnapshot.Row withAgeRule(StatutorySnapshot.Row r, Integer age, UUID moveTo) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                r.ratePercent(), r.wageCeiling(), age, moveTo, r.rounding());
    }

    private static StatutoryRules.Context context(List<LocalDate> liveDates) {
        return new StatutoryRules.Context(TODAY, false, Set.of(EE_PF, ER_EPF, ER_EPS, EDLI, ADMIN), liveDates, epfRows(),
                Map.of("employeeesic", "ESIC", "employeresic", "ESIC", "gratuity", "Gratuity"));
    }

    private static StatutoryRules.Result check(StatutoryProposal proposal) {
        return StatutoryRules.check(proposal, context(List.of(FIRST_VERSION)));
    }

    /**
     * The context the service gives a late notice (step 2a-3): the comparison with the version it replaces, and the
     * date of the next live version after it ({@code null} when none).
     */
    private static StatutoryRules.Context lateNoticeContext(List<LocalDate> liveDates,
                                                            LateNoticeComparison.Result comparison,
                                                            LocalDate nextLiveDate) {
        StatutoryRules.Context plain = context(liveDates);
        return new StatutoryRules.Context(plain.today(), plain.newCategory(), plain.componentIds(),
                plain.liveVersionDates(), plain.previousRows(), plain.otherCategoryNames(), comparison, nextLiveDate);
    }

    /** The saved EPF version from {@link #FIRST_VERSION} with the fixture's rows, in display order. */
    private static StatutoryVersionView epfVersion() {
        List<StatutoryRowView> rows = new ArrayList<>();
        List<StatutorySnapshot.Row> snapshotRows = epfRows();
        for (int i = 0; i < snapshotRows.size(); i++) {
            StatutorySnapshot.Row r = snapshotRows.get(i);
            rows.add(new StatutoryRowView(r.componentId(), UUID.randomUUID(), i + 1, r.name(), r.paidBy(),
                    r.reportField(), r.active(), r.ratePercent(), r.wageCeiling(), r.stopAtAge(),
                    r.moveToComponentId(), null, r.rounding()));
        }
        return new StatutoryVersionView(UUID.randomUUID(), FIRST_VERSION, StatutoryVersionStatus.ACTIVE, true,
                EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, true, false, "Seeded EPF", null, null, rows);
    }

    private static List<String> fields(StatutoryRules.Result result) {
        return result.problems().stream().map(StatutoryRules.Problem::field).toList();
    }

    // ---------------------------------------------------------------------------------------------- happy path

    @Test
    void aFutureChangeWithEveryRow_hasNoProblemsAndNoWarnings() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(EDLI, r -> withRate(r, "0.75")))));

        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).isEmpty();
    }

    // ---------------------------------------------------------------------------------------------- dates

    @Test
    void today_withoutLateNotice_isRejected() {
        StatutoryRules.Result result = check(proposal(TODAY, false, epf(epfRows())));

        assertThat(fields(result)).containsExactly("effectiveFrom");
        assertThat(result.problems().getFirst().message()).contains("future date").contains("20-Dec-2026");
    }

    @Test
    void tomorrow_isTheFirstAllowedDate() {
        assertThat(check(proposal(TODAY.plusDays(1), false, epf(epfRows()))).ok()).isTrue();
    }

    /**
     * A late government notice may start on a date that has already started, and the warning says what payroll does
     * with the credits already made from it (step 2a-3, plan §18 AT-9): a rate change gets arrears. The comparison is
     * the one the service makes: the proposal against the version it replaces.
     */
    @Test
    void lateNotice_allowsAPastDate_andWarnsAboutArrears() {
        StatutoryProposal notice = proposal(LocalDate.of(2026, 10, 1), true,
                epf(epfWith(EDLI, r -> withRate(r, "0.75"))));

        StatutoryRules.Result result = StatutoryRules.check(notice, lateNoticeContext(List.of(FIRST_VERSION),
                LateNoticeComparison.compare(epfVersion(), notice.snapshot()), null));

        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).containsExactly("Back-dated change (late government notice): credits already "
                + "made from 01-Oct-2026 get arrears for the rate change (EDLI 0.50% → 0.75%), one correction credit "
                + "per credit, paid in the first month that isn't released. Payroll posts them right after you save "
                + "and checks again every night.");
    }

    /**
     * With a later live version, the notice's range ends the day before it, and the warning names that day; every rate
     * the notice changes is listed, in the rows' order (step 2a-3, plan §18 AT-9). The later version's own warning
     * still follows.
     */
    @Test
    void lateNotice_beforeALaterVersion_warnsOfArrearsUpToTheDayBeforeIt_forEveryRateItChanges() {
        LocalDate july = LocalDate.of(2026, 7, 1);
        List<StatutorySnapshot.Row> rows = new ArrayList<>();
        for (StatutorySnapshot.Row r : epfRows()) {
            rows.add(r.componentId().equals(EE_PF) ? withRate(r, "10")
                    : r.componentId().equals(EDLI) ? withRate(r, "0.75") : r);
        }
        StatutoryProposal notice = proposal(LocalDate.of(2026, 4, 1), true, epf(rows));

        StatutoryRules.Result result = StatutoryRules.check(notice, lateNoticeContext(List.of(FIRST_VERSION, july),
                LateNoticeComparison.compare(epfVersion(), notice.snapshot()), july));

        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).containsExactly(
                "Back-dated change (late government notice): credits already made from 01-Apr-2026 to 30-Jun-2026 get "
                        + "arrears for the rate change (Employee PF 12.00% → 10.00%; EDLI 0.50% → 0.75%), one "
                        + "correction credit per credit, paid in the first month that isn't released. Payroll posts "
                        + "them right after you save and checks again every night.",
                "A later change from 01-Jul-2026 is already scheduled. It was made from the older values, so check "
                        + "that it still has the right numbers.");
    }

    /** A notice that only renames a row or changes a report field moves no money (step 2a-3, plan §18 AT-8, AT-9). */
    @Test
    void lateNotice_thatChangesOnlyNamesOrReportFields_warnsThatNoCreditAlreadyMadeChanges() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>();
        for (StatutorySnapshot.Row r : epfRows()) {
            rows.add(r.componentId().equals(ADMIN) ? withName(r, "PF Admin Charges")
                    : r.componentId().equals(EDLI) ? new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(),
                    "ECR: EDLI", r.active(), r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(),
                    r.rounding()) : r);
        }
        StatutoryProposal notice = proposal(LocalDate.of(2026, 10, 1), true, epf(rows));

        StatutoryRules.Result result = StatutoryRules.check(notice, lateNoticeContext(List.of(FIRST_VERSION),
                LateNoticeComparison.compare(epfVersion(), notice.snapshot()), null));

        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).containsExactly("Back-dated change (late government notice): only names or "
                + "report fields change, so no credit already made changes.");
    }

    /**
     * A notice that changes more than rates (a ceiling, a row switched off) gets no automatic arrears: the warning
     * gives the reasons and sends the Super Admin to settle by hand (step 2a-3, plan §18 AS-22, AT-9), even though it
     * also changes a rate.
     */
    @Test
    void lateNotice_thatChangesMoreThanRates_warnsThatNoArrearsAreWorkedOut_withTheReasons() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>();
        for (StatutorySnapshot.Row r : epfRows()) {
            rows.add(r.componentId().equals(EE_PF) ? new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(),
                    r.reportField(), r.active(), r.ratePercent(), new BigDecimal("21000"), r.stopAtAge(),
                    r.moveToComponentId(), r.rounding())
                    : r.componentId().equals(EDLI) ? withActive(r, false)
                    : r.componentId().equals(ADMIN) ? withRate(r, "0.65") : r);
        }
        StatutoryProposal notice = proposal(LocalDate.of(2026, 10, 1), true, epf(rows));

        StatutoryRules.Result result = StatutoryRules.check(notice, lateNoticeContext(List.of(FIRST_VERSION),
                LateNoticeComparison.compare(epfVersion(), notice.snapshot()), null));

        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).containsExactly("Back-dated change (late government notice) that isn't only a "
                + "rate change (the wage ceiling of Employee PF changed; EDLI was switched off): payroll works out no "
                + "arrears for credits already made from 01-Oct-2026. Settle what they owe by hand (CA list item 16).");
    }

    /**
     * Without a comparison (the service has none when no live version starts before the date, which the checker
     * refuses anyway) there is no late-notice warning at all.
     */
    @Test
    void lateNotice_withoutAComparison_givesNoLateNoticeWarning() {
        StatutoryRules.Result result = check(proposal(LocalDate.of(2026, 10, 1), true,
                epf(epfWith(EDLI, r -> withRate(r, "0.75")))));

        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).isEmpty();
    }

    /**
     * The three late-notice texts (step 2a-3, §9 of the build brief), each with an open range (no later version) and a
     * closed one (the day before the next live version); the names-only text names no range.
     */
    @Test
    void lateNoticeWarning_givesTheThreeTexts_withAnOpenAndAClosedRange() {
        LocalDate april = LocalDate.of(2026, 4, 1);
        LocalDate july = LocalDate.of(2026, 7, 1);
        LateNoticeComparison.RateChange esic = new LateNoticeComparison.RateChange(UUID.randomUUID(), "Employee ESIC",
                PaidBy.WORKER, UUID.randomUUID(), null, new BigDecimal("0.7500"), new BigDecimal("1"));
        LateNoticeComparison.Result ratesOnly = new LateNoticeComparison.Result(true, List.of(), List.of(esic));
        LateNoticeComparison.Result namesOnly = new LateNoticeComparison.Result(true, List.of(), List.of());
        LateNoticeComparison.Result more = new LateNoticeComparison.Result(false,
                List.of("the wage ceiling of Employee PF changed", "a row was added (New Levy)"), List.of(esic));

        String arrears = "Back-dated change (late government notice): credits already made %s get arrears for the "
                + "rate change (Employee ESIC 0.75% → 1.00%), one correction credit per credit, paid in the first "
                + "month that isn't released. Payroll posts them right after you save and checks again every night.";
        assertThat(StatutoryRules.lateNoticeWarning(april, null, ratesOnly))
                .isEqualTo(arrears.replace("%s", "from 01-Apr-2026"));
        assertThat(StatutoryRules.lateNoticeWarning(april, july, ratesOnly))
                .isEqualTo(arrears.replace("%s", "from 01-Apr-2026 to 30-Jun-2026"));

        String names = "Back-dated change (late government notice): only names or report fields change, so no credit "
                + "already made changes.";
        assertThat(StatutoryRules.lateNoticeWarning(april, null, namesOnly)).isEqualTo(names);
        assertThat(StatutoryRules.lateNoticeWarning(april, july, namesOnly)).isEqualTo(names);

        String byHand = "Back-dated change (late government notice) that isn't only a rate change (the wage ceiling of "
                + "Employee PF changed; a row was added (New Levy)): payroll works out no arrears for credits already "
                + "made %s. Settle what they owe by hand (CA list item 16).";
        assertThat(StatutoryRules.lateNoticeWarning(april, null, more))
                .isEqualTo(byHand.replace("%s", "from 01-Apr-2026"));
        assertThat(StatutoryRules.lateNoticeWarning(april, july, more))
                .isEqualTo(byHand.replace("%s", "from 01-Apr-2026 to 30-Jun-2026"));
    }

    @Test
    void lateNotice_withAFutureDate_isRejected() {
        StatutoryRules.Result result = check(proposal(FUTURE, true, epf(epfRows())));

        assertThat(fields(result)).containsExactly("lateNotice");
    }

    @Test
    void lateNotice_beforeTheCategorysFirstVersion_isRejected() {
        StatutoryRules.Result result = check(proposal(LocalDate.of(2025, 12, 31), true, epf(epfRows())));

        assertThat(fields(result)).containsExactly("effectiveFrom");
        assertThat(result.problems().getFirst().message()).contains("first version (01-Jan-2026)");
    }

    @Test
    void aDateThatAlreadyHasALiveVersion_isRejected() {
        StatutoryRules.Result result = StatutoryRules.check(proposal(FUTURE, false, epf(epfRows())),
                context(List.of(FIRST_VERSION, FUTURE)));

        assertThat(fields(result)).containsExactly("effectiveFrom");
        assertThat(result.problems().getFirst().message()).contains("already has a version from 01-Apr-2027");
    }

    @Test
    void aLaterScheduledChange_givesAWarningButNoProblem() {
        StatutoryRules.Result result = StatutoryRules.check(
                proposal(LocalDate.of(2027, 2, 1), false, epf(epfWith(EDLI, r -> withRate(r, "0.75")))),
                context(List.of(FIRST_VERSION, FUTURE)));

        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).anyMatch(w -> w.contains("A later change from 01-Apr-2027"));
    }

    @Test
    void blankReason_isRejected() {
        StatutoryRules.Result result = StatutoryRules.check(
                new StatutoryProposal(FUTURE, false, "  ", epf(epfRows())), context(List.of(FIRST_VERSION)));

        assertThat(fields(result)).containsExactly("reason");
    }

    // ---------------------------------------------------------------------------------------------- full snapshot

    @Test
    void leavingOutAnExistingRow_isRejected() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>(epfRows());
        rows.removeLast();

        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(rows)));

        assertThat(fields(result)).containsExactly("rows");
        assertThat(result.problems().getFirst().message()).contains("switch it off instead of leaving it out");
    }

    @Test
    void listingARowTwice_isRejected() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>(epfRows());
        rows.add(withName(rows.get(3), "EDLI again"));

        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(rows)));

        assertThat(fields(result)).containsExactly("rows[5].componentId");
    }

    @Test
    void aRowFromAnotherCategory_isRejected() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>(epfRows());
        rows.add(row(UUID.randomUUID(), "Stranger", PaidBy.COMPANY, "1"));

        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(rows)));

        assertThat(fields(result)).containsExactly("rows[5].componentId");
    }

    @Test
    void noRowsAtAll_isRejected() {
        assertThat(fields(check(proposal(FUTURE, false, epf(List.of()))))).contains("rows");
    }

    // ---------------------------------------------------------------------------------------------- values

    @Test
    void rateOutside0To100_isRejected() {
        StatutoryRules.Result above = check(proposal(FUTURE, false, epf(epfWith(EDLI, r -> withRate(r, "100.0001")))));
        StatutoryRules.Result negative = check(proposal(FUTURE, false, epf(epfWith(EDLI, r -> withRate(r, "-1")))));

        assertThat(fields(above)).containsExactly("rows[3].ratePercent");
        assertThat(fields(negative)).containsExactly("rows[3].ratePercent");
    }

    @Test
    void zeroRate_isAllowedOnAnExistingRow_butNotOnANewRow() {
        StatutoryRules.Result existing = check(proposal(FUTURE, false, epf(epfWith(EDLI, r -> withRate(r, "0")))));
        List<StatutorySnapshot.Row> rows = new ArrayList<>(epfRows());
        rows.add(row(null, "New Levy", PaidBy.COMPANY, "0"));
        StatutoryRules.Result added = check(proposal(FUTURE, false, epf(rows)));

        assertThat(existing.ok()).isTrue();
        assertThat(fields(added)).containsExactly("rows[5].ratePercent");
    }

    @Test
    void wageCeilingOfZero_isRejected() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(EE_PF, r -> new StatutorySnapshot.Row(
                r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(), r.ratePercent(), BigDecimal.ZERO,
                null, null, r.rounding())))));

        assertThat(fields(result)).containsExactly("rows[0].wageCeiling");
    }

    @Test
    void blankReportField_isRejected() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(EDLI, r -> new StatutorySnapshot.Row(
                r.componentId(), r.name(), r.paidBy(), " ", r.active(), r.ratePercent(), null, null, null, r.rounding())))));

        assertThat(fields(result)).containsExactly("rows[3].reportField");
    }

    @Test
    void wageLimitRule_needsALimit_andEveryoneMustNotHaveOne() {
        StatutorySnapshot noLimit = new StatutorySnapshot(true, EligibilityRule.WAGE_LIMIT, null,
                EligibilityPeriod.HALF_YEAR, true, epfRows());
        StatutorySnapshot strayLimit = new StatutorySnapshot(true, EligibilityRule.EVERYONE, new BigDecimal("21000"),
                EligibilityPeriod.MONTH, true, epfRows());

        assertThat(fields(check(proposal(FUTURE, false, noLimit)))).containsExactly("wageLimit");
        assertThat(fields(check(proposal(FUTURE, false, strayLimit)))).containsExactly("wageLimit");
    }

    // ---------------------------------------------------------------------------------------------- names

    @Test
    void aNameUsedByAnotherCategory_isRejected_ignoringCaseAndSpaces() {
        StatutoryRules.Result result = check(proposal(FUTURE, false,
                epf(epfWith(EDLI, r -> withName(r, " employee  ESIC ")))));

        assertThat(fields(result)).containsExactly("rows[3].name");
        assertThat(result.problems().getFirst().message()).contains("already used by a row in ESIC");
    }

    @Test
    void twoRowsWithTheSameName_areRejected() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(ADMIN, r -> withName(r, "e d l i")))));

        assertThat(fields(result)).containsExactly("rows[4].name");
    }

    @Test
    void renamingARow_isFine() {
        StatutoryRules.Result result = check(proposal(FUTURE, false,
                epf(epfWith(ADMIN, r -> withName(r, "PF Admin Charges")))));

        assertThat(result.ok()).isTrue();
    }

    // ---------------------------------------------------------------------------------------------- age rule

    @Test
    void anAgeRuleNeedsBothTheAgeAndTheTarget() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(ER_EPS, r -> withAgeRule(r, 58, null)))));

        assertThat(fields(result)).containsExactly("rows[2].stopAtAge");
    }

    @Test
    void anAgeRuleCantMoveTheAmountToItself() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(ER_EPS, r -> withAgeRule(r, 58, ER_EPS)))));

        assertThat(fields(result)).containsExactly("rows[2].moveToComponentId");
    }

    @Test
    void anAgeRuleCanOnlyMoveTheAmountToTheSameSide() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(ER_EPS, r -> withAgeRule(r, 58, EE_PF)))));

        assertThat(fields(result)).containsExactly("rows[2].moveToComponentId");
        assertThat(result.problems().getFirst().message()).contains("paid by the same side (Company)");
    }

    @Test
    void anAgeRuleCantPointAtARowOutsideTheCategory() {
        StatutoryRules.Result result = check(proposal(FUTURE, false,
                epf(epfWith(ER_EPS, r -> withAgeRule(r, 58, UUID.randomUUID())))));

        assertThat(fields(result)).containsExactly("rows[2].moveToComponentId");
    }

    @Test
    void anAgeOutsideTheSaneRange_isRejected() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(ER_EPS, r -> withAgeRule(r, 0, ER_EPF)))));

        assertThat(fields(result)).containsExactly("rows[2].stopAtAge");
    }

    @Test
    void switchingOffEmployerEpf_whileEpsMovesItsAmountThere_isRejected() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(ER_EPF, r -> withActive(r, false)))));

        assertThat(fields(result)).containsExactly("rows[2].moveToComponentId");
        assertThat(result.problems().getFirst().message()).contains("\"Employer EPF\" can't be switched off");
    }

    @Test
    void switchingOffBothEpsAndEmployerEpf_isAllowed_becauseAnInactiveRowMovesNothing() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>();
        for (StatutorySnapshot.Row r : epfRows()) {
            rows.add(r.componentId().equals(ER_EPF) || r.componentId().equals(ER_EPS) ? withActive(r, false) : r);
        }

        assertThat(check(proposal(FUTURE, false, epf(rows))).ok()).isTrue();
    }

    // ---------------------------------------------------------------------------------------------- active rows

    @Test
    void anActiveCategoryNeedsAtLeastOneActiveRow() {
        List<StatutorySnapshot.Row> allOff = epfRows().stream().map(r -> withActive(r, false)).toList();

        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(allOff)));

        assertThat(fields(result)).containsExactly("rows");
    }

    @Test
    void anInactiveCategory_mayHaveEveryRowOff() {
        List<StatutorySnapshot.Row> allOff = epfRows().stream().map(r -> withActive(r, false)).toList();
        StatutorySnapshot inactive = new StatutorySnapshot(false, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH,
                true, allOff);

        assertThat(check(proposal(FUTURE, false, inactive)).ok()).isTrue();
    }

    // ---------------------------------------------------------------------------------------------- warnings

    @Test
    void aPaidByChange_givesAWarning() {
        StatutoryRules.Result result = check(proposal(FUTURE, false, epf(epfWith(EDLI, r -> withPaidBy(r, PaidBy.WORKER)))));

        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).singleElement().asString()
                .contains("\"EDLI\" is paid by the worker").contains("01-Apr-2027");
    }

    // ---------------------------------------------------------------------------------------------- new category

    @Test
    void aNewCategory_mustStartActive() {
        StatutorySnapshot inactive = new StatutorySnapshot(false, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH,
                false, List.of(row(null, "LWF Worker", PaidBy.WORKER, "0.2")));
        StatutoryRules.Context context = new StatutoryRules.Context(TODAY, true, Set.of(), List.of(), List.of(), Map.of());

        StatutoryRules.Result result = StatutoryRules.check(proposal(FUTURE, false, inactive), context);

        assertThat(fields(result)).containsExactly("categoryActive");
    }

    @Test
    void aNewCategory_backDatedByLateNotice_explainsThatNothingAlreadyCreditedChanges() {
        StatutorySnapshot snapshot = new StatutorySnapshot(true, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH,
                false, List.of(row(null, "LWF Worker", PaidBy.WORKER, "0.2")));
        StatutoryRules.Context context = new StatutoryRules.Context(TODAY, true, Set.of(), List.of(), List.of(), Map.of());

        StatutoryRules.Result result = StatutoryRules.check(proposal(LocalDate.of(2026, 7, 1), true, snapshot), context);

        assertThat(result.ok()).isTrue();
        assertThat(result.warnings()).singleElement().asString().contains("OFF in every Pay Structure");
    }

    // ---------------------------------------------------------------------------------------------- all at once

    @Test
    void everyProblemIsReportedAtOnce() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>(epfWith(EDLI, r -> withRate(r, "150")));
        rows.set(4, withName(rows.get(4), "Gratuity"));
        StatutoryProposal bad = new StatutoryProposal(TODAY, false, "", epf(rows));

        StatutoryRules.Result result = check(bad);

        assertThat(fields(result)).containsExactlyInAnyOrder("effectiveFrom", "reason", "rows[3].ratePercent", "rows[4].name");
    }
}
