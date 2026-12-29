package in.anytimework.atwbackend.payroll.monthend.application;

import in.anytimework.atwbackend.payroll.credit.application.MonthNetCheck;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.DeductionRow;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.EarningRow;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.StatutoryRow;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonth;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthLine;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthLineRepository;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The money half of "Close fully" (step 2c, plan §18 AZ-3, AZ-11, AZ-12): works out every worker's month at the company
 * by rule P, freezes it ({@link PayrollWorkerMonth} and its rows) and posts each non-zero rounding as one ROUNDING
 * credit, so the month's credits add up to the pay slip's net. Runs inside the full close's transaction, under its
 * month lock (no credit can be written to the month meanwhile), before the month is marked FULLY_CLOSED; a month
 * already frozen is left alone, so it runs at most once per month.
 *
 * <p>Queries: the five aggregates and two name reads of {@link MonthFiguresService#workOut}, then, only when some
 * rounding isn't zero, one for each worker's latest payable credit and one to load them; the inserts are batched.</p>
 */
@Component
public class MonthEndRounder {

    private static final Logger log = LoggerFactory.getLogger(MonthEndRounder.class);

    private final MonthFiguresService figures;
    private final PayrollCreditRepository credits;
    private final PayrollWorkerMonthRepository workerMonths;
    private final PayrollWorkerMonthLineRepository workerMonthLines;
    private final ObjectMapper objectMapper;
    private final MonthNetCheck monthNetCheck;

    public MonthEndRounder(MonthFiguresService figures, PayrollCreditRepository credits,
                           PayrollWorkerMonthRepository workerMonths, PayrollWorkerMonthLineRepository workerMonthLines,
                           ObjectMapper objectMapper, MonthNetCheck monthNetCheck) {
        this.figures = figures;
        this.credits = credits;
        this.workerMonths = workerMonths;
        this.workerMonthLines = workerMonthLines;
        this.objectMapper = objectMapper;
        this.monthNetCheck = monthNetCheck;
    }

    /** What a freeze did: how many workers' months it froze, and the ROUNDING credits it posted. */
    public record Result(int workers, int roundingCredits, BigDecimal roundOff, BigDecimal roundingTotal) {
    }

    /**
     * Freezes one company's month and posts its ROUNDING credits.
     *
     * @param close the month's close row, locked by the caller, released (EARNINGS_CLOSED) and not yet fully closed
     * @param at    when the month is fully closed: each ROUNDING credit is released at it
     * @throws IllegalStateException when the month isn't released, or is already fully closed or frozen
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result freeze(PayrollMonthClose close, Instant at) {
        Objects.requireNonNull(close, "close");
        Objects.requireNonNull(at, "at");
        if (close.getState() != PayrollMonthCloseState.EARNINGS_CLOSED || close.isFiguresFrozen()) {
            throw new IllegalStateException("Month " + close.getYearMonth() + " of company " + close.getCompanyId()
                    + " can't be frozen: it is " + close.getState() + (close.isFiguresFrozen() ? ", frozen" : ""));
        }
        if (workerMonths.existsByPayrollMonthCloseId(close.getId())) {
            throw new IllegalStateException("Month " + close.getYearMonth() + " of company " + close.getCompanyId()
                    + " already has frozen figures");
        }
        UUID companyId = close.getCompanyId();
        YearMonth month = close.getYearMonth();
        Map<UUID, WorkerMonthFigures> byWorker = figures.workOut(companyId, month);
        if (byWorker.isEmpty()) {
            return new Result(0, 0, BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(6));
        }

        Map<UUID, PayrollCredit> sourceByWorker = new HashMap<>();
        if (byWorker.values().stream().anyMatch(f -> f.roundingAmount().signum() != 0)) {
            for (PayrollCredit c : credits.findAllById(credits.findLatestPayableCreditIdPerWorker(companyId,
                    month.atDay(1)))) {
                sourceByWorker.put(c.getWorkerId(), c);
            }
        }

        List<WorkerMonthFigures> ordered = byWorker.values().stream()
                .sorted(Comparator.comparing(f -> f.workerId().toString()))
                .toList();
        List<PayrollCredit> roundingCredits = new ArrayList<>();
        Map<UUID, PayrollCredit> roundingByWorker = new HashMap<>();
        for (WorkerMonthFigures f : ordered) {
            if (f.roundingAmount().signum() == 0) {
                continue;
            }
            PayrollCredit source = sourceByWorker.get(f.workerId());
            if (source == null) {
                throw new IllegalStateException("Worker " + f.workerId() + " has month figures but no payable credit in "
                        + month + " at company " + companyId);
            }
            PayrollCredit rounding = PayrollCredit.rounding(source, month, f.roundingAmount(),
                    RoundingSnapshot.of(f).toJson(objectMapper), at);
            roundingCredits.add(rounding);
            roundingByWorker.put(f.workerId(), rounding);
        }
        credits.saveAll(roundingCredits);
        if (!roundingCredits.isEmpty()) {
            // A rounding changes the worker's payable net: raise or resolve MONTH_NET_NEGATIVE now, like every posting
            // (plan §18 AS-62), in this transaction. It takes no lock, so the month lock order stays as it is.
            monthNetCheck.checkPosted(roundingCredits);
        }

        List<PayrollWorkerMonth> months = new ArrayList<>(ordered.size());
        for (WorkerMonthFigures f : ordered) {
            PayrollCredit rounding = roundingByWorker.get(f.workerId());
            months.add(new PayrollWorkerMonth(close.getId(), f.workerId(), companyId, month, f.netRounding(), f.gross(),
                    f.workerStatutory(), f.companyStatutory(), f.toFunds(), f.deductionTotal(), f.netBeforeRounding(),
                    f.roundOff(), f.net(), f.exactNet(), f.roundingAmount(), rounding == null ? null : rounding.getId()));
        }
        List<PayrollWorkerMonth> saved = workerMonths.saveAll(months);

        List<PayrollWorkerMonthLine> lines = new ArrayList<>();
        BigDecimal roundOff = BigDecimal.ZERO.setScale(2);
        BigDecimal roundingTotal = BigDecimal.ZERO.setScale(6);
        for (int i = 0; i < ordered.size(); i++) {
            WorkerMonthFigures f = ordered.get(i);
            UUID monthId = saved.get(i).getId();
            int order = 0;
            for (EarningRow e : f.earnings()) {
                lines.add(PayrollWorkerMonthLine.earning(monthId, order++, e.payComponentId(), e.workMonth(),
                        e.section(), e.goesTo(), e.takesLeftover(), e.exact(), e.amount()));
            }
            for (StatutoryRow s : f.statutory()) {
                lines.add(PayrollWorkerMonthLine.statutory(monthId, order++, s.statutoryComponentId(), s.paidBy(),
                        s.rateId(), s.rounding(), s.exact(), s.amount()));
            }
            for (DeductionRow d : f.deductions()) {
                lines.add(PayrollWorkerMonthLine.deduction(monthId, order++, d.deductionId(), d.exact(), d.amount()));
            }
            roundOff = roundOff.add(f.roundOff());
            roundingTotal = roundingTotal.add(f.roundingAmount());
        }
        workerMonthLines.saveAll(lines);
        log.info("Froze {} for company {}: {} workers, {} ROUNDING credits, round off {}", month, companyId,
                ordered.size(), roundingCredits.size(), roundOff);
        return new Result(ordered.size(), roundingCredits.size(), roundOff, roundingTotal);
    }

    /**
     * A ROUNDING credit's snapshot (JSON): the month figures it was worked out from. Field names are stored: never
     * rename.
     */
    record RoundingSnapshot(String rule, String netRounding, BigDecimal gross, BigDecimal workerStatutory,
                            BigDecimal toFunds, BigDecimal deductions, BigDecimal netBeforeRounding,
                            BigDecimal roundOff, BigDecimal net, BigDecimal exactNet, BigDecimal rounding) {

        static RoundingSnapshot of(WorkerMonthFigures f) {
            return new RoundingSnapshot("MONTH_END_ROUNDING", f.netRounding().name(), f.gross(), f.workerStatutory(),
                    f.toFunds(), f.deductionTotal(), f.netBeforeRounding(), f.roundOff(), f.net(), f.exactNet(),
                    f.roundingAmount());
        }

        String toJson(ObjectMapper mapper) {
            return mapper.writeValueAsString(this);
        }
    }
}
