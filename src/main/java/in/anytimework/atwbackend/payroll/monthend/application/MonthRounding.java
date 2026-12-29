package in.anytimework.atwbackend.payroll.monthend.application;

import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.DeductionRow;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.EarningRow;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.StatutoryRow;
import in.anytimework.atwbackend.payroll.monthend.domain.NetRounding;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Rule P, the month-end rounding of one worker's month at one company (step 2c, plan §18 P and AZ-7, AZ-10, AZ-11). Pure:
 * no database, no clock. The caller sums the payable credits' lines into rows (one per component and destination, one
 * per work month for step 2b's adjustment, one per statutory row and payer, one per deduction) and reads the setting.
 *
 * <ol>
 *   <li>Each earnings row rounds half-up to the paisa. The gross is the exact gross rounded half-up to the paisa; the
 *       difference (the leftover paisa) goes to one wallet component row: Balance of Pay Rate, else Basic Pay, else the
 *       largest; never a fund row or the adjustment. With no such row the gross is the sum of the rounded rows.</li>
 *   <li>Each statutory row rounds by its own rule ({@link StatutoryRounding}); each payer's total is the sum of its
 *       rounded rows.</li>
 *   <li>Each deduction rounds half-up to the paisa; the total is their sum. To funds is the sum of the rounded fund
 *       rows.</li>
 *   <li>Net before rounding = gross − worker statutory − to funds − deductions; net = that, rounded by
 *       {@link NetRounding}; round off = net − net before rounding. The ROUNDING credit's amount = net − the exact net of
 *       the credits.</li>
 * </ol>
 */
public final class MonthRounding {

    private static final int PAISA = 2;
    private static final int CREDIT_SCALE = 6;
    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(PAISA);

    private MonthRounding() {
    }

    /**
     * One earnings row's exact month total.
     *
     * @param payComponentId the component; {@code null} for step 2b's month-end adjustment
     * @param workMonth      the month an adjustment adjusts; {@code null} for a component row
     * @param kind           the component's built-in kind (from the newest version used), {@code null} when unknown
     *                       or for an adjustment; picks the row that takes the leftover paisa
     * @param displayOrder   the component's place on that version (ties between equally large rows)
     */
    public record EarningInput(UUID payComponentId, YearMonth workMonth, PaySection section, PayDestination goesTo,
                               ComponentKind kind, int displayOrder, BigDecimal exact) {
    }

    /**
     * One statutory row's exact month total.
     *
     * @param rateId   the rate row the month's latest credit used for this row
     * @param rounding that rate row's rule ({@code null} = kept to the paisa)
     */
    public record StatutoryInput(UUID statutoryComponentId, PaidBy paidBy, UUID rateId, StatutoryRounding rounding,
                                 BigDecimal exact) {
    }

    /** One worker deduction's exact month total, in the order the deductions were first taken. */
    public record DeductionInput(UUID deductionId, BigDecimal exact) {
    }

    /**
     * One worker's month at one company.
     *
     * @param exactNet the exact net of the month's payable credits (ROUNDING credits left out)
     */
    public record Input(UUID workerId, UUID companyId, YearMonth payrollMonth, NetRounding netRounding,
                        List<EarningInput> earnings, List<StatutoryInput> statutory, List<DeductionInput> deductions,
                        BigDecimal exactNet) {
    }

    /** Rounds one worker's month; the figures come back {@link MonthFiguresStatus#PROVISIONAL}. */
    public static WorkerMonthFigures round(Input in) {
        Objects.requireNonNull(in, "input");
        NetRounding netRounding = Objects.requireNonNull(in.netRounding(), "netRounding");

        // 1. Earnings, and the leftover paisa.
        List<EarningInput> earningInputs = in.earnings();
        BigDecimal[] rounded = new BigDecimal[earningInputs.size()];
        BigDecimal exactGross = BigDecimal.ZERO;
        BigDecimal roundedSum = ZERO_MONEY;
        for (int i = 0; i < earningInputs.size(); i++) {
            BigDecimal exact = earningInputs.get(i).exact();
            rounded[i] = money(exact);
            exactGross = exactGross.add(exact);
            roundedSum = roundedSum.add(rounded[i]);
        }
        BigDecimal gross = money(exactGross);
        BigDecimal leftover = gross.subtract(roundedSum);
        int target = -1;
        if (leftover.signum() != 0) {
            target = leftoverRow(earningInputs);
            if (target >= 0) {
                rounded[target] = rounded[target].add(leftover);
            } else {
                gross = roundedSum;
            }
        }
        List<EarningRow> earnings = new ArrayList<>(earningInputs.size());
        BigDecimal toFunds = ZERO_MONEY;
        for (int i = 0; i < earningInputs.size(); i++) {
            EarningInput e = earningInputs.get(i);
            earnings.add(new EarningRow(e.payComponentId(), e.workMonth(), e.section(), e.goesTo(), exact(e.exact()),
                    rounded[i], i == target));
            if (e.goesTo() == PayDestination.FUND) {
                toFunds = toFunds.add(rounded[i]);
            }
        }

        // 2. Statutory rows, each by its own rule.
        List<StatutoryRow> statutory = new ArrayList<>(in.statutory().size());
        BigDecimal workerStatutory = ZERO_MONEY;
        BigDecimal companyStatutory = ZERO_MONEY;
        for (StatutoryInput s : in.statutory()) {
            StatutoryRounding rule = s.rounding() == null ? StatutoryRounding.NONE : s.rounding();
            BigDecimal amount = rule.apply(s.exact());
            statutory.add(new StatutoryRow(s.statutoryComponentId(), s.paidBy(), s.rateId(), rule, exact(s.exact()),
                    amount));
            if (s.paidBy() == PaidBy.WORKER) {
                workerStatutory = workerStatutory.add(amount);
            } else {
                companyStatutory = companyStatutory.add(amount);
            }
        }

        // 3. Deductions.
        List<DeductionRow> deductions = new ArrayList<>(in.deductions().size());
        BigDecimal deductionTotal = ZERO_MONEY;
        for (DeductionInput d : in.deductions()) {
            BigDecimal amount = money(d.exact());
            deductions.add(new DeductionRow(d.deductionId(), exact(d.exact()), amount));
            deductionTotal = deductionTotal.add(amount);
        }

        // 4. The net, its round off and the ROUNDING credit.
        BigDecimal netBeforeRounding = gross.subtract(workerStatutory).subtract(toFunds).subtract(deductionTotal);
        BigDecimal net = netRounding.apply(netBeforeRounding);
        BigDecimal roundOff = net.subtract(netBeforeRounding);
        BigDecimal exactNet = exact(in.exactNet() == null ? BigDecimal.ZERO : in.exactNet());
        BigDecimal roundingAmount = net.setScale(CREDIT_SCALE, RoundingMode.UNNECESSARY).subtract(exactNet);
        return new WorkerMonthFigures(in.workerId(), in.companyId(), in.payrollMonth(), MonthFiguresStatus.PROVISIONAL,
                netRounding, earnings, statutory, deductions, gross, workerStatutory, companyStatutory, toFunds,
                deductionTotal, netBeforeRounding, roundOff, net, exactNet, roundingAmount);
    }

    /**
     * The interim rule, for a company's month fully closed before step 2c ({@link MonthFiguresStatus#CLOSED_BEFORE_ROUNDING};
     * plan §18 AI-18, AZ-8): every figure rounded up to the paisa on its own (each row, each total, the net), no
     * leftover paisa, no round off and no ROUNDING credit. Used only where such a month shares a pay slip with a month
     * rounded by rule P; a report of that month alone keeps its old code.
     */
    public static WorkerMonthFigures legacy(Input in) {
        Objects.requireNonNull(in, "input");
        List<EarningRow> earnings = new ArrayList<>(in.earnings().size());
        BigDecimal exactGross = BigDecimal.ZERO;
        BigDecimal exactFunds = BigDecimal.ZERO;
        for (EarningInput e : in.earnings()) {
            BigDecimal exact = exact(e.exact());
            earnings.add(new EarningRow(e.payComponentId(), e.workMonth(), e.section(), e.goesTo(), exact,
                    roundUp(exact), false));
            exactGross = exactGross.add(exact);
            if (e.goesTo() == PayDestination.FUND) {
                exactFunds = exactFunds.add(exact);
            }
        }
        List<StatutoryRow> statutory = new ArrayList<>(in.statutory().size());
        BigDecimal exactWorker = BigDecimal.ZERO;
        BigDecimal exactCompany = BigDecimal.ZERO;
        for (StatutoryInput s : in.statutory()) {
            BigDecimal exact = exact(s.exact());
            statutory.add(new StatutoryRow(s.statutoryComponentId(), s.paidBy(), s.rateId(),
                    s.rounding() == null ? StatutoryRounding.NONE : s.rounding(), exact, roundUp(exact)));
            if (s.paidBy() == PaidBy.WORKER) {
                exactWorker = exactWorker.add(exact);
            } else {
                exactCompany = exactCompany.add(exact);
            }
        }
        List<DeductionRow> deductions = new ArrayList<>(in.deductions().size());
        BigDecimal exactDeductions = BigDecimal.ZERO;
        for (DeductionInput d : in.deductions()) {
            BigDecimal exact = exact(d.exact());
            deductions.add(new DeductionRow(d.deductionId(), exact, roundUp(exact)));
            exactDeductions = exactDeductions.add(exact);
        }
        BigDecimal exactNet = exact(in.exactNet() == null ? BigDecimal.ZERO : in.exactNet());
        BigDecimal net = roundUp(exactNet);
        return new WorkerMonthFigures(in.workerId(), in.companyId(), in.payrollMonth(),
                MonthFiguresStatus.CLOSED_BEFORE_ROUNDING, in.netRounding(), earnings, statutory, deductions,
                roundUp(exactGross), roundUp(exactWorker), roundUp(exactCompany), roundUp(exactFunds),
                roundUp(exactDeductions), net, ZERO_MONEY, net, exactNet, BigDecimal.ZERO.setScale(CREDIT_SCALE));
    }

    /**
     * The interim rule's rounding (plan §18 AI-18): to 3 decimals half-up, then up to the paisa; a negative amount
     * moves toward zero. The same as {@code PayrollReportService.roundUpAtMonthEnd}.
     */
    static BigDecimal roundUp(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(3, RoundingMode.HALF_UP)
                .setScale(PAISA, RoundingMode.CEILING);
    }

    /**
     * The row that takes the leftover paisa (AZ-7): among the wallet component rows, Balance of Pay Rate, else Basic
     * Pay, else the largest exact amount (ties: the component's place, then its id); {@code -1} when there is none.
     */
    static int leftoverRow(List<EarningInput> rows) {
        int balance = -1;
        int basic = -1;
        int largest = -1;
        Comparator<EarningInput> bigger = Comparator.comparing(EarningInput::exact)
                .thenComparing(Comparator.comparingInt(EarningInput::displayOrder).reversed())
                .thenComparing(e -> e.payComponentId().toString(), Comparator.reverseOrder());
        for (int i = 0; i < rows.size(); i++) {
            EarningInput row = rows.get(i);
            if (row.payComponentId() == null || row.goesTo() != PayDestination.WALLET) {
                continue;
            }
            if (row.kind() == ComponentKind.BALANCE_OF_PAY_RATE && balance < 0) {
                balance = i;
            } else if (row.kind() == ComponentKind.BASIC_PAY && basic < 0) {
                basic = i;
            }
            if (largest < 0 || bigger.compare(row, rows.get(largest)) > 0) {
                largest = i;
            }
        }
        return balance >= 0 ? balance : basic >= 0 ? basic : largest;
    }

    /** Half-up to the paisa (C7). */
    static BigDecimal money(BigDecimal exact) {
        return (exact == null ? BigDecimal.ZERO : exact).setScale(PAISA, RoundingMode.HALF_UP);
    }

    /** An exact amount at the credits' scale (6 decimals). */
    private static BigDecimal exact(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(CREDIT_SCALE, RoundingMode.HALF_UP);
    }
}
