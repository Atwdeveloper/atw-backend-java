package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotalRepository;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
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
 * which is worked out against the totals but not added to them until it is released (plan §18 N).</p>
 *
 * <p>Runs inside the caller's transaction.</p>
 */
@Component
class RunningTotals {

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

        /** Adds saved statutory lines (a release adds its credits' lines). */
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

        /** One statutory line's row, base and amount. */
        record Line(UUID componentId, BigDecimal base, BigDecimal amount) {
        }
    }
}
