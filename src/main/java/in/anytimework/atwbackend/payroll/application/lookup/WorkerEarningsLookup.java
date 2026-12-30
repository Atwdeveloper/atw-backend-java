package in.anytimework.atwbackend.payroll.application.lookup;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One worker's pay as payroll credits it, for the wallet (Earnings). Read-only; joins the caller's transaction.
 *
 * <p><b>The totals rule</b> (wallet build D2). For each payroll month, the exact 6-decimal {@code net_amount} of that
 * month's RELEASED credits is summed across every company and rounded with the pay slip's month rounding (today
 * {@code PayrollReportService.roundUpAtMonthEnd}: 3 decimals half up, then up to the paisa). Then the months are
 * added. PENDING and HELD are worked out the same way.</p>
 *
 * <ul>
 *   <li>Released equals the sum of the worker's pay slips' {@code totalReleasedNet}, and Pending equals the sum of
 *       their {@code totalPendingNet}. Held is trial pay, which no pay slip shows.</li>
 *   <li>FORFEITED never counts.</li>
 *   <li>The wallet never rounds pay itself. Step 2c (month-end rounding) must keep this lookup the single place the
 *       wallet's rule lives: if it changes how a month is rounded, it changes it here.</li>
 * </ul>
 *
 * <p>A soft-deleted worker's credits count like anyone's: earned pay is never withheld. Credit types, statuses and
 * release kinds are plain strings (the names of {@code CreditType}, {@code PayrollCreditStatus} and
 * {@code ReleaseKind}), because the wallet may only use payroll's lookup package.</p>
 */
public interface WorkerEarningsLookup {

    /**
     * Totals over every payroll month (see the rule above). Zeros for a worker with no credits or an unknown id. Never
     * throws for a valid id. One query.
     */
    Totals totals(UUID workerId);

    /**
     * Released before and after adding these not-yet-posted RELEASED net changes (wallet slice 3): each payroll month
     * is rounded with its change in it, as the totals rule rounds it once the change is posted, so {@code after} is
     * exactly what {@link #totals} would give then. A month that has no credit yet counts from 0. One query.
     *
     * @param releasedNetChangeByMonth the exact change of each payroll month's RELEASED net (either sign); empty for no
     *                                 change
     */
    ReleasedChange releasedWithChange(UUID workerId, Map<YearMonth, BigDecimal> releasedNetChangeByMonth);

    /**
     * Released of each of these workers (the totals rule), for the wallet's below-zero list (slice 3). Every id is a
     * key; a worker with no released pay, or an unknown id, maps to 0.00. One query per 1,000 ids.
     */
    Map<UUID, BigDecimal> released(Collection<UUID> workerIds);

    /**
     * One page of the worker's HELD, PENDING and RELEASED credits, newest first in a fixed order (credit date, then
     * created time, then id, all descending). FORFEITED is never returned. The pageable's sort is ignored. At most two
     * queries (the page and its count), and one company lookup for the page's company names.
     *
     * @param payrollMonth only the credits paid in this month; {@code null} = every month
     * @param statuses     any of {@code HELD}, {@code PENDING} and {@code RELEASED}; {@code null} or empty = all three
     * @return a Spring Data page (the wallet controller wraps it with {@code PageResponse.from}); empty for an unknown
     *         worker
     * @throws IllegalArgumentException when {@code statuses} holds anything else, {@code FORFEITED} included (the
     *                                  wallet checks what a client sends first)
     */
    Page<EarningLine> earnings(UUID workerId, YearMonth payrollMonth, Set<String> statuses, Pageable pageable);

    /**
     * The worker's three balances, each the sum of its rounded month figures.
     *
     * @param released pay credited to the worker: what the wallet can pay out from
     * @param pending  Salary pay waiting for its month's release or the worker's exit
     * @param held     unpaid trial pay waiting for the trial's outcome
     */
    record Totals(BigDecimal released, BigDecimal pending, BigDecimal held) {

        /**
         * Every amount is required and kept at 2 decimals.
         *
         * @throws ArithmeticException when an amount has more than 2 decimals (a month figure is in paisa)
         */
        public Totals {
            released = inPaisa(released, "released");
            pending = inPaisa(pending, "pending");
            held = inPaisa(held, "held");
        }

        private static BigDecimal inPaisa(BigDecimal amount, String name) {
            return Objects.requireNonNull(amount, name).setScale(2, RoundingMode.UNNECESSARY);
        }
    }

    /**
     * The worker's Released before and after a change ({@link #releasedWithChange}), each the sum of its rounded month
     * figures.
     */
    record ReleasedChange(BigDecimal before, BigDecimal after) {

        /** Both required and kept at 2 decimals. */
        public ReleasedChange {
            before = Objects.requireNonNull(before, "before").setScale(2, RoundingMode.UNNECESSARY);
            after = Objects.requireNonNull(after, "after").setScale(2, RoundingMode.UNNECESSARY);
        }
    }

    /**
     * One credit on the worker's Earnings page.
     *
     * @param creditDate   the day worked; for a month-end adjustment, the last employed day of the month it adjusts
     * @param payrollMonth the month the credit is paid in (its pay slip)
     * @param companyName  the company's name; "Unknown company" when the company is deleted
     * @param creditType   a {@code CreditType} name, for example {@code DAY}, {@code SALARY_DAY}, {@code OVERTIME} or
     *                     {@code CORRECTION} (payroll may add types)
     * @param status       {@code HELD}, {@code PENDING} or {@code RELEASED}
     * @param netAmount    the credit's net as stored: 6 decimals, either sign (a correction or a month-end adjustment
     *                     can be below zero). A single credit is never rounded, so a month's lines need not add up to
     *                     its rounded total
     * @param releasedAt   when it was released; {@code null} unless RELEASED
     * @param releaseKind  {@code AT_ONCE}, {@code MONTH_RELEASE} or {@code EXIT}; {@code null} unless RELEASED
     * @param trial        whether the day is in the vacancy's trial window
     */
    record EarningLine(UUID creditId, LocalDate creditDate, YearMonth payrollMonth, UUID companyId, String companyName,
                       String creditType, String status, BigDecimal netAmount, Instant releasedAt, String releaseKind,
                       boolean trial) {

        public EarningLine {
            Objects.requireNonNull(creditId, "creditId");
            Objects.requireNonNull(creditDate, "creditDate");
            Objects.requireNonNull(payrollMonth, "payrollMonth");
            Objects.requireNonNull(companyId, "companyId");
            Objects.requireNonNull(companyName, "companyName");
            Objects.requireNonNull(creditType, "creditType");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(netAmount, "netAmount");
        }
    }
}
