package in.anytimework.atwbackend.payroll.monthend.application;

import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.monthend.application.MonthRounding.DeductionInput;
import in.anytimework.atwbackend.payroll.monthend.application.MonthRounding.EarningInput;
import in.anytimework.atwbackend.payroll.monthend.application.MonthRounding.Input;
import in.anytimework.atwbackend.payroll.monthend.application.MonthRounding.StatutoryInput;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.EarningRow;
import in.anytimework.atwbackend.payroll.monthend.domain.NetRounding;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rule P, the month-end rounding of one worker's month at one company (step 2c, plan §18 AZ-7, AZ-10, AZ-11), on the
 * worked example the owner approved: an Hourly worker paid ₹2,500 in the month (Basic 1,250, HRA 625, Conveyance — the
 * Balance of Pay Rate — 458.375, Bonus 104.125 and EL 62.50 with each credit), PF 12% 150 and ESIC 0.75% 9.375, net
 * exactly 2,340.625. The pay slip then shows Conveyance 458.37 (the leftover paisa), gross 2,500.00, ESIC 9.38, net
 * before rounding 2,340.62, Round off +0.38 and NET PAY 2,341.00; the ROUNDING credit is 0.375.
 */
class MonthRoundingTest {

    private static final YearMonth JANUARY = YearMonth.of(2027, 1);
    private static final UUID WORKER = UUID.randomUUID();
    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BASIC = UUID.randomUUID();
    private static final UUID HRA = UUID.randomUUID();
    private static final UUID CONVEYANCE = UUID.randomUUID();
    private static final UUID BONUS = UUID.randomUUID();
    private static final UUID EL = UUID.randomUUID();
    private static final UUID PF = UUID.randomUUID();
    private static final UUID ESIC = UUID.randomUUID();
    private static final UUID EMPLOYER_EPF = UUID.randomUUID();

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static EarningInput wallet(UUID component, ComponentKind kind, int order, String exact) {
        return new EarningInput(component, null, kind.section(), PayDestination.WALLET, kind, order, bd(exact));
    }

    private static EarningInput fund(UUID component, ComponentKind kind, int order, String exact) {
        return new EarningInput(component, null, kind.section(), PayDestination.FUND, kind, order, bd(exact));
    }

    private static List<EarningInput> exampleEarnings() {
        return List.of(
                wallet(BASIC, ComponentKind.BASIC_PAY, 1, "1250.000000"),
                wallet(HRA, ComponentKind.ALLOWANCE, 2, "625.000000"),
                wallet(CONVEYANCE, ComponentKind.BALANCE_OF_PAY_RATE, 3, "458.375000"),
                wallet(BONUS, ComponentKind.STATUTORY_BONUS, 4, "104.125000"),
                wallet(EL, ComponentKind.EARNED_LEAVE, 5, "62.500000"));
    }

    private static List<StatutoryInput> exampleStatutory(StatutoryRounding esicRounding) {
        return List.of(
                new StatutoryInput(PF, PaidBy.WORKER, UUID.randomUUID(), StatutoryRounding.NONE, bd("150.000000")),
                new StatutoryInput(ESIC, PaidBy.WORKER, UUID.randomUUID(), esicRounding, bd("9.375000")));
    }

    private static Input example(NetRounding netRounding, StatutoryRounding esicRounding) {
        return new Input(WORKER, COMPANY, JANUARY, netRounding, exampleEarnings(), exampleStatutory(esicRounding),
                List.of(), bd("2340.625000"));
    }

    private static BigDecimal amountOf(WorkerMonthFigures f, UUID component) {
        return f.earnings().stream().filter(e -> component.equals(e.payComponentId())).findFirst().orElseThrow()
                .amount();
    }

    // ============================================================================================ the example

    @Test
    void theApprovedExample_putsTheLeftoverPaisaOnConveyance_andRoundsTheNetUpToTheRupee() {
        WorkerMonthFigures f = MonthRounding.round(example(NetRounding.UP_TO_RUPEE, StatutoryRounding.NONE));

        assertThat(f.status()).isEqualTo(MonthFiguresStatus.PROVISIONAL);
        assertThat(amountOf(f, BASIC)).isEqualByComparingTo("1250.00");
        assertThat(amountOf(f, HRA)).isEqualByComparingTo("625.00");
        assertThat(amountOf(f, CONVEYANCE)).as("458.375 rounds to 458.38, then gives the leftover paisa back")
                .isEqualTo(bd("458.37"));
        assertThat(amountOf(f, BONUS)).isEqualTo(bd("104.13"));
        assertThat(amountOf(f, EL)).isEqualTo(bd("62.50"));
        assertThat(f.earnings().stream().filter(EarningRow::takesLeftover).map(EarningRow::payComponentId))
                .containsExactly(CONVEYANCE);
        assertThat(f.earnings().stream().map(EarningRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .as("the lines add up to the gross").isEqualTo(f.gross());
        assertThat(f.gross()).isEqualTo(bd("2500.00"));
        assertThat(f.statutory()).extracting(WorkerMonthFigures.StatutoryRow::amount)
                .containsExactly(bd("150.00"), bd("9.38"));
        assertThat(f.workerStatutory()).isEqualTo(bd("159.38"));
        assertThat(f.companyStatutory()).isEqualTo(bd("0.00"));
        assertThat(f.toFunds()).isEqualTo(bd("0.00"));
        assertThat(f.deductionTotal()).isEqualTo(bd("0.00"));
        assertThat(f.netBeforeRounding()).isEqualTo(bd("2340.62"));
        assertThat(f.roundOff()).isEqualTo(bd("0.38"));
        assertThat(f.net()).isEqualTo(bd("2341.00"));
        assertThat(f.exactNet()).isEqualTo(bd("2340.625000"));
        assertThat(f.roundingAmount()).as("what the ROUNDING credit adds to the credits").isEqualTo(bd("0.375000"));
    }

    @Test
    void paisaNetRounding_keepsTheNetBeforeRounding_andTheRoundingIsTheHalfPaisaLeftBehind() {
        WorkerMonthFigures f = MonthRounding.round(example(NetRounding.PAISA, StatutoryRounding.NONE));

        assertThat(f.net()).isEqualTo(bd("2340.62"));
        assertThat(f.roundOff()).isEqualTo(bd("0.00"));
        assertThat(f.roundingAmount()).as("below zero: the credits carry 2,340.625").isEqualTo(bd("-0.005000"));
    }

    @Test
    void eachStatutoryRow_roundsByItsOwnRule() {
        WorkerMonthFigures up = MonthRounding.round(example(NetRounding.UP_TO_RUPEE, StatutoryRounding.UP));
        assertThat(up.statutory().get(1).amount()).isEqualTo(bd("10.00"));
        assertThat(up.netBeforeRounding()).isEqualTo(bd("2340.00"));
        assertThat(up.net()).as("already a whole rupee").isEqualTo(bd("2340.00"));
        assertThat(up.roundOff()).isEqualTo(bd("0.00"));
        assertThat(up.roundingAmount()).as("UP takes more than the credits did: to recover")
                .isEqualTo(bd("-0.625000"));

        WorkerMonthFigures nearest = MonthRounding.round(example(NetRounding.UP_TO_RUPEE, StatutoryRounding.NEAREST));
        assertThat(nearest.statutory().get(1).amount()).isEqualTo(bd("9.00"));
        assertThat(nearest.netBeforeRounding()).isEqualTo(bd("2341.00"));
        assertThat(nearest.net()).isEqualTo(bd("2341.00"));
        assertThat(nearest.statutory().get(1).rounding()).isEqualTo(StatutoryRounding.NEAREST);
    }

    @Test
    void aStatutoryRowWithNoRule_isKeptToThePaisa() {
        Input in = new Input(WORKER, COMPANY, JANUARY, NetRounding.PAISA, exampleEarnings(),
                List.of(new StatutoryInput(ESIC, PaidBy.WORKER, UUID.randomUUID(), null, bd("9.375000"))), List.of(),
                bd("2490.625000"));

        WorkerMonthFigures f = MonthRounding.round(in);

        assertThat(f.statutory().get(0).rounding()).isEqualTo(StatutoryRounding.NONE);
        assertThat(f.statutory().get(0).amount()).isEqualTo(bd("9.38"));
    }

    // ============================================================================================ C7 details

    @Test
    void everyLineRoundsHalfUp_aHalfPaisaGoesUp() {
        Input in = new Input(WORKER, COMPANY, JANUARY, NetRounding.PAISA,
                List.of(wallet(BASIC, ComponentKind.BASIC_PAY, 1, "100.005000"),
                        wallet(HRA, ComponentKind.ALLOWANCE, 2, "50.004999")),
                List.of(), List.of(new DeductionInput(UUID.randomUUID(), bd("10.005000"))), bd("140.004999"));

        WorkerMonthFigures f = MonthRounding.round(in);

        assertThat(f.gross()).as("150.009999 half-up").isEqualTo(bd("150.01"));
        assertThat(amountOf(f, BASIC)).as("100.005 goes up, and the lines already add up").isEqualTo(bd("100.01"));
        assertThat(amountOf(f, HRA)).isEqualTo(bd("50.00"));
        assertThat(f.deductions().get(0).amount()).isEqualTo(bd("10.01"));
        assertThat(f.net()).isEqualTo(bd("140.00"));
    }

    @Test
    void withoutBalanceOfPayRate_theLeftoverGoesToBasicPay() {
        Input in = new Input(WORKER, COMPANY, JANUARY, NetRounding.PAISA,
                List.of(wallet(BASIC, ComponentKind.BASIC_PAY, 1, "100.004000"),
                        wallet(HRA, ComponentKind.ALLOWANCE, 2, "200.004000"),
                        wallet(BONUS, ComponentKind.STATUTORY_BONUS, 3, "50.004000")),
                List.of(), List.of(), bd("350.012000"));

        WorkerMonthFigures f = MonthRounding.round(in);

        assertThat(f.gross()).isEqualTo(bd("350.01"));
        assertThat(amountOf(f, BASIC)).as("each row rounds down to .00; the paisa goes to Basic")
                .isEqualTo(bd("100.01"));
        assertThat(amountOf(f, HRA)).isEqualTo(bd("200.00"));
    }

    @Test
    void withoutBalanceOfPayRateOrBasic_theLeftoverGoesToTheLargestWalletRow_neverAFundRow() {
        Input in = new Input(WORKER, COMPANY, JANUARY, NetRounding.PAISA,
                List.of(wallet(HRA, ComponentKind.ALLOWANCE, 1, "200.004000"),
                        wallet(CONVEYANCE, ComponentKind.ALLOWANCE, 2, "100.004000"),
                        fund(BONUS, ComponentKind.STATUTORY_BONUS, 3, "900.004000")),
                List.of(), List.of(), bd("300.008000"));

        WorkerMonthFigures f = MonthRounding.round(in);

        assertThat(f.gross()).isEqualTo(bd("1200.01"));
        assertThat(amountOf(f, HRA)).isEqualTo(bd("200.01"));
        assertThat(amountOf(f, BONUS)).as("the fund row is bigger but never takes the paisa").isEqualTo(bd("900.00"));
        assertThat(f.toFunds()).isEqualTo(bd("900.00"));
        assertThat(f.netBeforeRounding()).as("the fund part is not in the net").isEqualTo(bd("300.01"));
    }

    @Test
    void withOnlyFundRowsAndAdjustments_theGrossIsTheSumOfItsRoundedRows() {
        EarningInput adjustment = new EarningInput(null, YearMonth.of(2026, 12), PaySection.PAY_RATE_BREAKUP,
                PayDestination.WALLET, null, Integer.MAX_VALUE, bd("-248.138958"));
        Input in = new Input(WORKER, COMPANY, JANUARY, NetRounding.PAISA,
                List.of(fund(BONUS, ComponentKind.STATUTORY_BONUS, 1, "100.004000"),
                        fund(EL, ComponentKind.EARNED_LEAVE, 2, "100.004000"), adjustment),
                List.of(), List.of(), bd("-248.138958"));

        WorkerMonthFigures f = MonthRounding.round(in);

        assertThat(f.earnings()).extracting(EarningRow::amount)
                .containsExactly(bd("100.00"), bd("100.00"), bd("-248.14"));
        assertThat(f.earnings()).noneMatch(EarningRow::takesLeftover);
        assertThat(f.gross()).as("the exact sum rounds to -48.13; no row may take the paisa").isEqualTo(bd("-48.14"));
        assertThat(f.earnings().get(2).monthEndAdjustment()).isTrue();
        assertThat(f.earnings().get(2).workMonth()).isEqualTo(YearMonth.of(2026, 12));
    }

    @Test
    void aNegativeNet_movesTowardZeroUpToTheRupee() {
        EarningInput adjustment = new EarningInput(null, YearMonth.of(2026, 12), PaySection.PAY_RATE_BREAKUP,
                PayDestination.WALLET, null, Integer.MAX_VALUE, bd("-10.400000"));
        Input in = new Input(WORKER, COMPANY, JANUARY, NetRounding.UP_TO_RUPEE, List.of(adjustment), List.of(),
                List.of(), bd("-10.400000"));

        WorkerMonthFigures f = MonthRounding.round(in);

        assertThat(f.netBeforeRounding()).isEqualTo(bd("-10.40"));
        assertThat(f.net()).isEqualTo(bd("-10.00"));
        assertThat(f.roundOff()).isEqualTo(bd("0.40"));
        assertThat(f.roundingAmount()).isEqualTo(bd("0.400000"));
    }

    @Test
    void theCompanysStatutoryRows_areTotalledButNeverTouchTheNet() {
        List<StatutoryInput> statutory = new ArrayList<>(exampleStatutory(StatutoryRounding.NONE));
        statutory.add(new StatutoryInput(EMPLOYER_EPF, PaidBy.COMPANY, UUID.randomUUID(), StatutoryRounding.UP,
                bd("91.750000")));
        Input in = new Input(WORKER, COMPANY, JANUARY, NetRounding.UP_TO_RUPEE, exampleEarnings(), statutory,
                List.of(), bd("2340.625000"));

        WorkerMonthFigures f = MonthRounding.round(in);

        assertThat(f.companyStatutory()).isEqualTo(bd("92.00"));
        assertThat(f.net()).isEqualTo(bd("2341.00"));
    }

    @Test
    void deductionsRoundOneByOne_andComeOffTheNet() {
        UUID canteen = UUID.randomUUID();
        UUID uniform = UUID.randomUUID();
        Input in = new Input(WORKER, COMPANY, JANUARY, NetRounding.UP_TO_RUPEE, exampleEarnings(),
                exampleStatutory(StatutoryRounding.NONE),
                List.of(new DeductionInput(canteen, bd("12.345000")), new DeductionInput(uniform, bd("100.000000"))),
                bd("2228.280000"));

        WorkerMonthFigures f = MonthRounding.round(in);

        assertThat(f.deductions()).extracting(WorkerMonthFigures.DeductionRow::deductionId)
                .containsExactly(canteen, uniform);
        assertThat(f.deductions()).extracting(WorkerMonthFigures.DeductionRow::amount)
                .containsExactly(bd("12.35"), bd("100.00"));
        assertThat(f.deductionTotal()).isEqualTo(bd("112.35"));
        assertThat(f.netBeforeRounding()).isEqualTo(bd("2228.27"));
        assertThat(f.net()).isEqualTo(bd("2229.00"));
    }

    @Test
    void anEmptyMonth_isZeroEverywhere() {
        WorkerMonthFigures f = MonthRounding.round(new Input(WORKER, COMPANY, JANUARY, NetRounding.UP_TO_RUPEE,
                List.of(), List.of(), List.of(), BigDecimal.ZERO));

        assertThat(f.gross()).isEqualTo(bd("0.00"));
        assertThat(f.net()).isEqualTo(bd("0.00"));
        assertThat(f.roundingAmount()).isZero();
    }

    // ============================================================================================ interim rule

    @Test
    void legacy_roundsEveryFigureUpOnItsOwn_withNoRoundOff() {
        WorkerMonthFigures f = MonthRounding.legacy(example(NetRounding.UP_TO_RUPEE, StatutoryRounding.UP));

        assertThat(f.status()).isEqualTo(MonthFiguresStatus.CLOSED_BEFORE_ROUNDING);
        assertThat(amountOf(f, CONVEYANCE)).isEqualTo(bd("458.38"));
        assertThat(amountOf(f, BONUS)).isEqualTo(bd("104.13"));
        assertThat(f.earnings()).noneMatch(EarningRow::takesLeftover);
        assertThat(f.gross()).isEqualTo(bd("2500.00"));
        assertThat(f.statutory().get(1).amount()).as("the row's rule isn't applied").isEqualTo(bd("9.38"));
        assertThat(f.net()).as("2,340.625 up to the paisa").isEqualTo(bd("2340.63"));
        assertThat(f.netBeforeRounding()).isEqualTo(f.net());
        assertThat(f.roundOff()).isEqualTo(bd("0.00"));
        assertThat(f.roundingAmount()).isZero();
    }

    @Test
    void netRounding_upToTheRupee_andPaisa() {
        assertThat(NetRounding.UP_TO_RUPEE.apply(bd("2340.01"))).isEqualTo(bd("2341.00"));
        assertThat(NetRounding.UP_TO_RUPEE.apply(bd("2340.00"))).isEqualTo(bd("2340.00"));
        assertThat(NetRounding.UP_TO_RUPEE.apply(bd("-0.99"))).isEqualTo(bd("0.00"));
        assertThat(NetRounding.PAISA.apply(bd("2340.62"))).isEqualTo(bd("2340.62"));
        assertThat(NetRounding.fromToken("PAISA")).isEqualTo(NetRounding.PAISA);
        assertThat(NetRounding.fromToken("SOMETHING")).isNull();
    }

    @Test
    void combine_provisionalWins_thenClosedBeforeRounding_thenFinal() {
        assertThat(MonthFiguresStatus.combine(List.of())).isEqualTo(MonthFiguresStatus.PROVISIONAL);
        assertThat(MonthFiguresStatus.combine(List.of(MonthFiguresStatus.FINAL, MonthFiguresStatus.PROVISIONAL,
                MonthFiguresStatus.CLOSED_BEFORE_ROUNDING))).isEqualTo(MonthFiguresStatus.PROVISIONAL);
        assertThat(MonthFiguresStatus.combine(List.of(MonthFiguresStatus.FINAL,
                MonthFiguresStatus.CLOSED_BEFORE_ROUNDING))).isEqualTo(MonthFiguresStatus.CLOSED_BEFORE_ROUNDING);
        assertThat(MonthFiguresStatus.combine(List.of(MonthFiguresStatus.FINAL, MonthFiguresStatus.FINAL)))
                .isEqualTo(MonthFiguresStatus.FINAL);
    }
}
