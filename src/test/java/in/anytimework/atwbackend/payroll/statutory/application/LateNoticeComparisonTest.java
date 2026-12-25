package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison.RateChange;
import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison.Result;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link LateNoticeComparison}: is a late government notice only a rate change against the version it replaces, and
 * which rates change (payroll redesign step 2a-3; plan §18 AS-22, AT-1, AT-8, AT-9). Only a rate change gets automatic
 * arrears; every other change that moves money is a reason to settle by hand; a name or a report field moves no money.
 * The save warning, the arrears pass and the late-notices list all read this one comparison.
 *
 * <p>Plain Java. The fixture is the seeded EPF category as saved: Employee PF (worker, 12%, ceiling ₹15,000), Employer
 * EPF (3.67%), Employer EPS (8.33%, moves to Employer EPF at 58), EDLI (0.5%) and Admin Charges (0.5%), in that display
 * order. The notice is the same version with the changes each test makes; every row of a new version has a new rate
 * row.</p>
 */
class LateNoticeComparisonTest {

    private static final UUID EE_PF = id("Employee PF");
    private static final UUID ER_EPF = id("Employer EPF");
    private static final UUID ER_EPS = id("Employer EPS");
    private static final UUID EDLI = id("EDLI");
    private static final UUID ADMIN = id("Admin Charges");

    /** The version the notice replaces. */
    private static final StatutoryVersionView BEFORE = epf("EPF from April 2025", r -> { });

    // =================================================================================================================
    // Only rates
    // =================================================================================================================

    /**
     * A notice that changes only rates is rate-only, with no reason; each changed row is listed in display order with
     * the rate row and the rate on both sides, its name and Paid by from the notice. Rows whose rate stays the same
     * aren't listed, though their rate row is new.
     */
    @Test
    void aNoticeThatChangesOnlyRates_isRateOnly_withEveryRateChangeInDisplayOrder() {
        StatutoryVersionView notice = notice(r -> {
            if (r.componentId.equals(EDLI)) {
                r.ratePercent = new BigDecimal("0.75");
            } else if (r.componentId.equals(EE_PF)) {
                r.ratePercent = new BigDecimal("10");
            }
        });

        Result result = LateNoticeComparison.compare(BEFORE, notice);

        assertThat(result.rateOnly()).isTrue();
        assertThat(result.reasons()).isEmpty();
        assertThat(result.rateChanges()).containsExactly(
                new RateChange(EE_PF, "Employee PF", PaidBy.WORKER, rateId(BEFORE, EE_PF), rateId(notice, EE_PF),
                        new BigDecimal("12"), new BigDecimal("10")),
                new RateChange(EDLI, "EDLI", PaidBy.COMPANY, rateId(BEFORE, EDLI), rateId(notice, EDLI),
                        new BigDecimal("0.5"), new BigDecimal("0.75")));
    }

    /** Nothing changed at all (a copy of the version) is rate-only too, with no rate change. */
    @Test
    void aNoticeThatChangesNothing_isRateOnly_withoutARateChange() {
        Result result = LateNoticeComparison.compare(BEFORE, notice(r -> { }));

        assertThat(result.rateOnly()).isTrue();
        assertThat(result.reasons()).isEmpty();
        assertThat(result.rateChanges()).isEmpty();
    }

    /**
     * A row's name and report field move no money (plan §18 AT-8), nor does the name the age rule's target shows: a
     * notice that changes only those is rate-only with no rate change. A renamed row whose rate changes is listed under
     * its new name.
     */
    @Test
    void namesAndReportFields_areIgnored_andARateChangeTakesTheNoticesName() {
        StatutoryVersionView namesOnly = notice(r -> {
            r.reportField = "New report field of " + r.name;
            if (r.componentId.equals(ADMIN)) {
                r.name = "PF Admin Charges";
            } else if (r.componentId.equals(ER_EPS)) {
                r.moveToName = "Employer EPF (renamed)";
            }
        });
        StatutoryVersionView renamedAndRated = notice(r -> {
            if (r.componentId.equals(ADMIN)) {
                r.name = "  PF Admin Charges ";
                r.ratePercent = new BigDecimal("0.65");
            }
        });

        Result names = LateNoticeComparison.compare(BEFORE, namesOnly);
        Result renamed = LateNoticeComparison.compare(BEFORE, renamedAndRated);

        assertThat(names.rateOnly()).isTrue();
        assertThat(names.reasons()).isEmpty();
        assertThat(names.rateChanges()).isEmpty();
        assertThat(renamed.rateOnly()).isTrue();
        assertThat(renamed.rateChanges()).extracting(RateChange::name).containsExactly("PF Admin Charges");
    }

    /**
     * Amounts are compared by value, never by their scale: a ceiling of 15000 against 15000.00, a rate of 0.5 against
     * 0.5000 and a wage limit of 21000 against 21000.00 are no change.
     */
    @Test
    void amountsAreComparedByValue_notByScale() {
        StatutoryVersionView before = version("ESIC-like before", true, EligibilityRule.WAGE_LIMIT,
                new BigDecimal("21000"), EligibilityPeriod.MONTH, true, epfRows(r -> { }));
        StatutoryVersionView notice = version("ESIC-like notice", true, EligibilityRule.WAGE_LIMIT,
                new BigDecimal("21000.00"), EligibilityPeriod.MONTH, true, epfRows(r -> {
                    r.rateId = id("notice rate row of " + r.name);
                    if (r.componentId.equals(EE_PF)) {
                        r.wageCeiling = new BigDecimal("15000.00");
                    } else if (r.componentId.equals(EDLI)) {
                        r.ratePercent = new BigDecimal("0.5000");
                    }
                }));

        Result result = LateNoticeComparison.compare(before, notice);

        assertThat(result.rateOnly()).isTrue();
        assertThat(result.reasons()).isEmpty();
        assertThat(result.rateChanges()).isEmpty();
    }

    // =================================================================================================================
    // More than rates: every change that moves money gives its reason
    // =================================================================================================================

    /** The category switched off or on, who is eligible, the wage limit, the eligibility period and the 50% rule. */
    @Test
    void everyCategoryRuleThatChanges_givesItsReason() {
        StatutoryVersionView off = version("off", false, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH,
                true, epfRows(r -> { }));
        Map<String, Result> cases = new LinkedHashMap<>();
        cases.put("the category was switched off", LateNoticeComparison.compare(BEFORE, off));
        cases.put("the category was switched on", LateNoticeComparison.compare(off, BEFORE));
        cases.put("who is eligible changed", LateNoticeComparison.compare(BEFORE, version("limit", true,
                EligibilityRule.WAGE_LIMIT, new BigDecimal("21000"), EligibilityPeriod.MONTH, true,
                epfRows(r -> { }))));
        cases.put("the wage limit changed", LateNoticeComparison.compare(
                version("21000", true, EligibilityRule.WAGE_LIMIT, new BigDecimal("21000"), EligibilityPeriod.MONTH,
                        true, epfRows(r -> { })),
                version("25000", true, EligibilityRule.WAGE_LIMIT, new BigDecimal("25000"), EligibilityPeriod.MONTH,
                        true, epfRows(r -> { }))));
        cases.put("the eligibility period changed", LateNoticeComparison.compare(BEFORE, version("half-year", true,
                EligibilityRule.EVERYONE, null, EligibilityPeriod.HALF_YEAR, true, epfRows(r -> { }))));
        cases.put("the 50% rule changed", LateNoticeComparison.compare(BEFORE, version("no 50%", true,
                EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, false, epfRows(r -> { }))));

        cases.forEach((reason, result) -> {
            assertThat(result.rateOnly()).as(reason).isFalse();
            assertThat(result.reasons()).as(reason).containsExactly(reason);
            assertThat(result.rateChanges()).as(reason).isEmpty();
        });
    }

    /**
     * Each row change that moves money: Paid by, switched off or on, the wage ceiling (also one set where there was
     * none), the age rule (its age or its target) and the rounding; and a row removed or added.
     */
    @Test
    void everyRowChangeThatMovesMoney_givesItsReason() {
        Map<String, StatutoryVersionView> cases = new LinkedHashMap<>();
        cases.put("Paid by of EDLI changed", notice(r -> {
            if (r.componentId.equals(EDLI)) {
                r.paidBy = PaidBy.WORKER;
            }
        }));
        cases.put("EDLI was switched off", notice(r -> {
            if (r.componentId.equals(EDLI)) {
                r.active = false;
            }
        }));
        cases.put("the wage ceiling of Employee PF changed", notice(r -> {
            if (r.componentId.equals(EE_PF)) {
                r.wageCeiling = new BigDecimal("21000");
            }
        }));
        cases.put("the wage ceiling of EDLI changed", notice(r -> {
            if (r.componentId.equals(EDLI)) {
                r.wageCeiling = new BigDecimal("15000");
            }
        }));
        cases.put("the age rule of Employer EPS changed", notice(r -> {
            if (r.componentId.equals(ER_EPS)) {
                r.stopAtAge = 60;
            }
        }));
        cases.put("the rounding of EDLI changed", notice(r -> {
            if (r.componentId.equals(EDLI)) {
                r.rounding = StatutoryRounding.NEAREST;
            }
        }));
        cases.put("a row was removed (Admin Charges)", version("without Admin Charges", true,
                EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, true, epfRows(r -> { }).subList(0, 4)));
        List<StatutoryRowView> withLevy = new ArrayList<>(epfRows(r -> { }));
        withLevy.add(new StatutoryRowView(id("New Levy"), id("rate row of New Levy"), 6, " New Levy ", PaidBy.COMPANY,
                "Not in any file", true, new BigDecimal("1"), null, null, null, null, StatutoryRounding.UP));
        cases.put("a row was added (New Levy)", version("with a levy", true, EligibilityRule.EVERYONE, null,
                EligibilityPeriod.MONTH, true, withLevy));

        cases.forEach((reason, notice) -> {
            Result result = LateNoticeComparison.compare(BEFORE, notice);
            assertThat(result.rateOnly()).as(reason).isFalse();
            assertThat(result.reasons()).as(reason).containsExactly(reason);
            assertThat(result.rateChanges()).as(reason).isEmpty();
        });

        Result movedElsewhere = LateNoticeComparison.compare(BEFORE, notice(r -> {
            if (r.componentId.equals(ER_EPS)) {
                r.moveToComponentId = EDLI;
                r.moveToName = "EDLI";
            }
        }));
        assertThat(movedElsewhere.reasons()).containsExactly("the age rule of Employer EPS changed");

        StatutoryVersionView edliOff = notice(r -> r.active = !r.componentId.equals(EDLI));
        assertThat(LateNoticeComparison.compare(edliOff, BEFORE).reasons()).containsExactly("EDLI was switched on");
    }

    /**
     * Several changes at once: the category's rules first, then each row's in the replaced version's display order
     * (Paid by, on/off, ceiling, age rule, rounding), a removed row in its place, and an added row last. The rates that
     * change are still listed though the notice isn't rate-only (the save warning names them), with the notice's
     * Paid by.
     */
    @Test
    void severalChanges_giveTheirReasonsInOrder_andTheRateChangesAreStillListed() {
        List<StatutoryRowView> rows = new ArrayList<>(epfRows(r -> {
            r.rateId = id("notice rate row of " + r.name);
            if (r.componentId.equals(EE_PF)) {
                r.paidBy = PaidBy.COMPANY;
            } else if (r.componentId.equals(EDLI)) {
                r.active = false;
                r.rounding = StatutoryRounding.NONE;
                r.paidBy = PaidBy.WORKER;
                r.ratePercent = new BigDecimal("0.75");
            }
        }).subList(0, 4));
        rows.add(new StatutoryRowView(id("New Levy"), id("rate row of New Levy"), 6, "New Levy", PaidBy.COMPANY,
                "Not in any file", true, new BigDecimal("1"), null, null, null, null, StatutoryRounding.UP));
        StatutoryVersionView notice = version("everything", true, EligibilityRule.EVERYONE, null,
                EligibilityPeriod.MONTH, false, rows);

        Result result = LateNoticeComparison.compare(BEFORE, notice);

        assertThat(result.rateOnly()).isFalse();
        assertThat(result.reasons()).containsExactly(
                "the 50% rule changed",
                "Paid by of Employee PF changed",
                "Paid by of EDLI changed",
                "EDLI was switched off",
                "the rounding of EDLI changed",
                "a row was removed (Admin Charges)",
                "a row was added (New Levy)");
        assertThat(result.rateChanges()).containsExactly(new RateChange(EDLI, "EDLI", PaidBy.WORKER,
                rateId(BEFORE, EDLI), rateId(notice, EDLI), new BigDecimal("0.5"), new BigDecimal("0.75")));
    }

    // =================================================================================================================
    // A proposal not saved yet (the save warning, plan §18 AT-9)
    // =================================================================================================================

    /**
     * A proposal's rows come in any order; the changes are read in the replaced version's display order. A proposed row
     * without a component id is a new row (a reason), and a proposed rate has no rate row yet.
     */
    @Test
    void aProposal_isReadInTheReplacedVersionsDisplayOrder_withNewRowsAsAdded_andNoNewRateRow() {
        StatutorySnapshot proposal = new StatutorySnapshot(true, EligibilityRule.EVERYONE, null,
                EligibilityPeriod.MONTH, true, List.of(
                        proposed(EDLI, "EDLI", PaidBy.COMPANY, "0.75"),
                        proposed(null, "New Levy", PaidBy.COMPANY, "1"),
                        proposed(ADMIN, "Admin Charges", PaidBy.COMPANY, "0.5"),
                        proposed(ER_EPS, "Employer EPS", PaidBy.COMPANY, "8.33", 58, ER_EPF),
                        proposed(ER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67"),
                        new StatutorySnapshot.Row(EE_PF, "Employee PF", PaidBy.WORKER, "ECR: employee share", true,
                                new BigDecimal("10"), new BigDecimal("15000"), null, null, StatutoryRounding.UP)));

        Result result = LateNoticeComparison.compare(BEFORE, proposal);

        assertThat(result.rateOnly()).isFalse();
        assertThat(result.reasons()).containsExactly("a row was added (New Levy)");
        assertThat(result.rateChanges()).containsExactly(
                new RateChange(EE_PF, "Employee PF", PaidBy.WORKER, rateId(BEFORE, EE_PF), null,
                        new BigDecimal("12"), new BigDecimal("10")),
                new RateChange(EDLI, "EDLI", PaidBy.COMPANY, rateId(BEFORE, EDLI), null,
                        new BigDecimal("0.5"), new BigDecimal("0.75")));
    }

    /**
     * A proposal with problems the rule checker reports anyway: a row without a name takes the replaced version's
     * name, a new row without one is "a row without a name", a row from elsewhere (a component id the replaced version
     * doesn't have) counts as added, and a row left out counts as removed.
     */
    @Test
    void aProposalWithAProblem_stillNamesEveryRow() {
        List<StatutorySnapshot.Row> rows = new ArrayList<>();
        for (StatutoryRowView r : BEFORE.rows()) {
            if (r.componentId().equals(ADMIN)) {
                continue;
            }
            String name = r.componentId().equals(EDLI) ? "  " : r.name();
            BigDecimal rate = r.componentId().equals(EDLI) ? new BigDecimal("0.75") : r.ratePercent();
            rows.add(new StatutorySnapshot.Row(r.componentId(), name, r.paidBy(), r.reportField(), r.active(), rate,
                    r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding()));
        }
        rows.add(proposed(null, " ", PaidBy.COMPANY, "1"));
        rows.add(proposed(id("Employee ESIC"), "Employee ESIC", PaidBy.WORKER, "0.75"));
        StatutorySnapshot proposal = new StatutorySnapshot(true, EligibilityRule.EVERYONE, null,
                EligibilityPeriod.MONTH, true, rows);

        Result result = LateNoticeComparison.compare(BEFORE, proposal);

        assertThat(result.reasons()).containsExactly(
                "a row was removed (Admin Charges)",
                "a row was added (a row without a name)",
                "a row was added (Employee ESIC)");
        assertThat(result.rateChanges()).extracting(RateChange::name).containsExactly("EDLI");
    }

    /** Both sides are required. */
    @Test
    void compare_needsBothSides() {
        assertThatThrownBy(() -> LateNoticeComparison.compare(null, BEFORE))
                .isInstanceOf(NullPointerException.class).hasMessage("previous");
        assertThatThrownBy(() -> LateNoticeComparison.compare(BEFORE, (StatutoryVersionView) null))
                .isInstanceOf(NullPointerException.class).hasMessage("next");
        assertThatThrownBy(() -> LateNoticeComparison.compare(BEFORE, (StatutorySnapshot) null))
                .isInstanceOf(NullPointerException.class).hasMessage("proposal");
    }

    // =================================================================================================================
    // Fixtures
    // =================================================================================================================

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("late-notice-comparison-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** One saved row, changed field by field ({@link #epfRows}). */
    private static final class RowEdit {
        UUID componentId;
        UUID rateId;
        int displayOrder;
        String name;
        PaidBy paidBy;
        String reportField;
        boolean active = true;
        BigDecimal ratePercent;
        BigDecimal wageCeiling;
        Integer stopAtAge;
        UUID moveToComponentId;
        String moveToName;
        StatutoryRounding rounding = StatutoryRounding.UP;

        RowEdit(UUID componentId, int displayOrder, String name, PaidBy paidBy, String reportField, String rate) {
            this.componentId = componentId;
            this.rateId = id("rate row of " + name);
            this.displayOrder = displayOrder;
            this.name = name;
            this.paidBy = paidBy;
            this.reportField = reportField;
            this.ratePercent = new BigDecimal(rate);
        }

        StatutoryRowView view() {
            return new StatutoryRowView(componentId, rateId, displayOrder, name, paidBy, reportField, active,
                    ratePercent, wageCeiling, stopAtAge, moveToComponentId, moveToName, rounding);
        }
    }

    /** The seeded EPF rows as saved, in display order, each passed through {@code change} first. */
    private static List<StatutoryRowView> epfRows(Consumer<RowEdit> change) {
        RowEdit employeePf = new RowEdit(EE_PF, 1, "Employee PF", PaidBy.WORKER, "ECR: employee share", "12");
        employeePf.wageCeiling = new BigDecimal("15000");
        RowEdit eps = new RowEdit(ER_EPS, 3, "Employer EPS", PaidBy.COMPANY, "ECR: EPS", "8.33");
        eps.stopAtAge = 58;
        eps.moveToComponentId = ER_EPF;
        eps.moveToName = "Employer EPF";
        List<RowEdit> rows = List.of(
                employeePf,
                new RowEdit(ER_EPF, 2, "Employer EPF", PaidBy.COMPANY, "ECR: employer share", "3.67"),
                eps,
                new RowEdit(EDLI, 4, "EDLI", PaidBy.COMPANY, "ECR: EDLI", "0.5"),
                new RowEdit(ADMIN, 5, "Admin Charges", PaidBy.COMPANY, "ECR: admin charges", "0.5"));
        rows.forEach(change);
        return rows.stream().map(RowEdit::view).toList();
    }

    /** A saved EPF version (everyone, monthly, the 50% rule on) with the seeded rows changed by {@code change}. */
    private static StatutoryVersionView epf(String label, Consumer<RowEdit> change) {
        return version(label, true, EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, true, epfRows(change));
    }

    /** The notice: the replaced version with new rate rows for every row, then changed by {@code change}. */
    private static StatutoryVersionView notice(Consumer<RowEdit> change) {
        return epf("EPF late notice", r -> {
            r.rateId = id("notice rate row of " + r.name);
            change.accept(r);
        });
    }

    private static StatutoryVersionView version(String label, boolean categoryActive, EligibilityRule rule,
                                                BigDecimal wageLimit, EligibilityPeriod period, boolean fiftyPercent,
                                                List<StatutoryRowView> rows) {
        return new StatutoryVersionView(id(label), LocalDate.of(2026, 4, 1), StatutoryVersionStatus.ACTIVE,
                categoryActive, rule, wageLimit, period, fiftyPercent, true, label, null, null, rows);
    }

    private static UUID rateId(StatutoryVersionView version, UUID componentId) {
        return version.rows().stream().filter(r -> r.componentId().equals(componentId)).findFirst().orElseThrow()
                .rateId();
    }

    private static StatutorySnapshot.Row proposed(UUID componentId, String name, PaidBy paidBy, String rate) {
        return proposed(componentId, name, paidBy, rate, null, null);
    }

    private static StatutorySnapshot.Row proposed(UUID componentId, String name, PaidBy paidBy, String rate,
                                                  Integer stopAtAge, UUID moveTo) {
        return new StatutorySnapshot.Row(componentId, name, paidBy, "Report " + name, true, new BigDecimal(rate), null,
                stopAtAge, moveTo, StatutoryRounding.UP);
    }
}
