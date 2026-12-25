package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotalRepository;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A worker's running totals for one month (plan §9.5): what each capped statutory row (Employee PF today) has
 * already taken this month across every company, which the engine needs to cap the next credit (spec §3.3).
 *
 * <p>The month is the credit's payroll month, the month it is paid in (plan §18 AL-9): a late credit paid in December
 * for a November day is capped against what the worker has already taken in December and adds to December. The
 * ceiling, rate and rounding still come from the work date's rate row.</p>
 *
 * <p>{@link #lock} creates any missing rows and locks them until the transaction ends, always in the same order, so
 * credits of the same worker and month (two assignments, two sweeps, two app instances) run one after the other
 * instead of both using the same headroom. {@link #peek} reads without locking, for an unpaid-trial (HELD) credit,
 * which is worked out against the totals but not added to them until it is released (plan §18 N), and for a
 * correction's preview.</p>
 *
 * <p>A new credit only adds ({@link Month#add(PayResult)}). A correction (plan §18 AS) and a release from HELD apply
 * signed lines ({@link Month#applySigned}): a total can go down, never below zero.</p>
 *
 * <p>Runs inside the caller's transaction.</p>
 */
@Component
class RunningTotals {

    private static final Logger log = LoggerFactory.getLogger(RunningTotals.class);

    private final PayrollRunningTotalRepository repository;

    RunningTotals(PayrollRunningTotalRepository repository) {
        this.repository = repository;
    }

    /**
     * Creates the missing rows and locks the worker's rows for {@code month} (a payroll month); nothing is read when
     * {@code rowIds} is empty.
     */
    Month lock(UUID workerId, YearMonth month, Collection<UUID> rowIds) {
        if (rowIds.isEmpty()) {
            return new Month(Map.of(), true);
        }
        // Postgres orders uuids by their bytes, which is the order of their lower-case text, not UUID.compareTo
        // (signed longs). Inserting in that order too keeps every transaction's lock order the same.
        List<UUID> ordered = rowIds.stream().distinct().sorted(Comparator.comparing(UUID::toString)).toList();
        for (UUID id : ordered) {
            repository.insertIfMissing(workerId, month.atDay(1), id);
        }
        Map<UUID, PayrollRunningTotal> rows = new HashMap<>();
        repository.lockAll(workerId, month.atDay(1), ordered).forEach(t -> rows.put(t.getStatutoryComponentId(), t));
        return new Month(rows, true);
    }

    /** The worker's totals for {@code month} without locking or creating rows (a HELD credit only reads them). */
    Month peek(UUID workerId, YearMonth month, Collection<UUID> rowIds) {
        if (rowIds.isEmpty()) {
            return new Month(Map.of(), false);
        }
        Map<UUID, PayrollRunningTotal> rows = new HashMap<>();
        repository.findByWorkerIdAndPeriodMonthAndStatutoryComponentIdIn(workerId, month.atDay(1), Set.copyOf(rowIds))
                .forEach(t -> rows.put(t.getStatutoryComponentId(), t));
        return new Month(rows, false);
    }

    /** One worker's totals for one month, as read or locked. */
    static final class Month {

        private final Map<UUID, PayrollRunningTotal> rows;
        private final boolean locked;

        private Month(Map<UUID, PayrollRunningTotal> rows, boolean locked) {
            this.rows = rows;
            this.locked = locked;
        }

        /** What each row has taken this month (the engine's {@code alreadyThisMonth}). */
        Map<UUID, BigDecimal> already() {
            Map<UUID, BigDecimal> out = new HashMap<>();
            rows.forEach((id, t) -> out.put(id, t.getAmountUsed()));
            return out;
        }

        /**
         * Adds a credit's capped rows to the month (saved by the transaction). Only rows this month was locked for are
         * added; the rest of the result's statutory rows have no ceiling.
         */
        void add(PayResult result) {
            add(result.statutoryRows().stream()
                    .map(r -> new Line(r.componentId(), r.base(), r.amount()))
                    .toList());
        }

        /** Adds lines that are never negative (a new credit's own statutory rows: {@link #add(PayResult)}). */
        void add(List<Line> lines) {
            if (!locked) {
                throw new IllegalStateException("Only locked totals can grow");
            }
            for (Line line : lines) {
                PayrollRunningTotal t = rows.get(line.componentId());
                if (t != null) {
                    t.add(line.base(), line.amount());
                }
            }
        }

        /**
         * Applies saved statutory lines of either sign: a correction's change (plan §18 AS), and a release from HELD,
         * whose credits may include HELD corrections with negative lines. The lines of each row are netted first (so
         * the order of the credits never matters: a correction's −20 and its original's +60 make +40 whichever comes
         * first), then applied with {@link PayrollRunningTotal#applyCorrection}: an increase is added in full, and a
         * decrease is taken off but never below zero. What could not be taken off is logged (WARN) and returned, so a
         * correction can record it. Only rows this month was locked for change; the rest have no ceiling.
         *
         * @return what each row could not take off, only for rows that had such a shortfall (usually empty)
         * @throws IllegalStateException when the totals were only peeked at
         */
        Map<UUID, PayrollRunningTotal.Shortfall> applySigned(List<Line> lines) {
            if (!locked) {
                throw new IllegalStateException("Only locked totals can change");
            }
            Map<UUID, BigDecimal[]> net = new LinkedHashMap<>();
            for (Line line : lines) {
                if (rows.containsKey(line.componentId())) {
                    BigDecimal[] sum = net.computeIfAbsent(line.componentId(),
                            k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                    sum[0] = sum[0].add(line.base());
                    sum[1] = sum[1].add(line.amount());
                }
            }
            Map<UUID, PayrollRunningTotal.Shortfall> shortfalls = new LinkedHashMap<>();
            net.forEach((componentId, sum) -> {
                PayrollRunningTotal t = rows.get(componentId);
                PayrollRunningTotal.Shortfall shortfall = t.applyCorrection(sum[0], sum[1]);
                if (shortfall.base().signum() != 0 || shortfall.amount().signum() != 0) {
                    log.warn("The running total of statutory component {} for worker {} in {} would have gone below"
                                    + " zero: {} of base and {} of amount could not be taken off (it stays at zero)",
                            componentId, t.getWorkerId(), t.getPeriodMonth(), shortfall.base(), shortfall.amount());
                    shortfalls.put(componentId, shortfall);
                }
            });
            return shortfalls;
        }

        /** One statutory line's row, base and amount. */
        record Line(UUID componentId, BigDecimal base, BigDecimal amount) {
        }
    }
}
