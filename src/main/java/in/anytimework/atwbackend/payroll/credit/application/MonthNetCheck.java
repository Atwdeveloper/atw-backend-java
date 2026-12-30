package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository.MonthNetCandidate;
import in.anytimework.atwbackend.payroll.engine.PayText;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The MONTH_NET_NEGATIVE anomaly (plan §18 AS-62, the detail of AS-28 and P9): one open per worker and payroll month,
 * across companies (TR-PAY-30), while the worker's payable net for that month is below zero. The payable net is the
 * exact sum of {@code net_amount} over the worker's PENDING and RELEASED credits of the month; HELD and FORFEITED
 * credits are left out, and nothing is rounded.
 *
 * <p><b>When it is checked.</b> After every posting that changes a payable net, as the posting's last step and in its
 * transaction ({@link #checkPosted}): a day's new credits ({@link PayrollCreditService#ingestDay}), a trial's release
 * (each month it releases into), a correction (each month it posts into) and, since step 2c, the ROUNDING credits
 * "Close fully" posts (from the month-end package, which is why the class is public). Below zero with none open, one is raised,
 * naming the credit whose posting took the month below zero and that credit's company; at zero or more with one open,
 * it resolves by itself (no admin; the note says so). Every night {@link #recheck} looks again at every open one and
 * every worker-month that got a credit lately.</p>
 *
 * <p><b>No new lock.</b> The check runs after the posting took its locks (the assignment lock, the exit marker, the
 * month locks ascending, the running totals), reads one sum and writes only anomaly rows: the raise is one INSERT that
 * does nothing when one is already open ({@code uq_payroll_anomaly_open_month_net}), the resolve one UPDATE that does
 * nothing when none is. Two postings of the same worker-month at the same moment (two assignments, say) each sum
 * before the other commits, so the anomaly can be left out of date until the next posting or the nightly step puts it
 * right; that is accepted (AS-62) instead of a lock every posting would wait for.</p>
 *
 * <p>Correction credits still never raise the per-credit NEGATIVE_NET (AS-28): a correction that takes money back
 * shows up here, as its month's net, instead.</p>
 */
@Component
public class MonthNetCheck implements PayrollMonthNetCheckService {

    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    /** The worker-months of one posting, oldest month first (the order the month locks were taken in). */
    private static final Comparator<WorkerMonth> MONTH_ORDER = Comparator.comparing(WorkerMonth::month)
            .thenComparing(m -> m.workerId().toString());

    private final PayrollAnomalyRepository anomalies;
    private final Clock clock;
    private final ReleasedPayWatch releasedPay;

    MonthNetCheck(PayrollAnomalyRepository anomalies, Clock clock, ReleasedPayWatch releasedPay) {
        this.anomalies = anomalies;
        this.clock = clock;
        this.releasedPay = releasedPay;
    }

    /**
     * Checks each payroll month these just-posted credits went into (see {@link #check}), oldest month first. A month
     * is named by the first of its credits with a net below zero (the one that took the month down), else by its last
     * one. A month that got only HELD credits is skipped: they aren't in the payable net, so it didn't change. Runs in
     * the caller's transaction, after the credits are saved (or released).
     *
     * <p>Then, being every posting's last step, it also tells the wallet about RELEASED credits below zero
     * ({@link ReleasedPayWatch#afterPosting}, wallet slice 3): the wallet takes those workers' wallet locks (after every
     * payroll lock) and records any worker now below zero. Nothing is refused there.</p>
     *
     * @param posted the credits the posting saved or released, in the order it did so
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkPosted(Collection<PayrollCredit> posted) {
        Map<WorkerMonth, List<PayrollCredit>> byMonth = new TreeMap<>(MONTH_ORDER);
        for (PayrollCredit credit : posted) {
            PayrollCreditStatus status = credit.getStatus();
            if (status == PayrollCreditStatus.PENDING || status == PayrollCreditStatus.RELEASED) {
                byMonth.computeIfAbsent(new WorkerMonth(credit.getWorkerId(), credit.getPayrollYearMonth()),
                        k -> new ArrayList<>()).add(credit);
            }
        }
        byMonth.forEach((month, credits) -> {
            PayrollCredit trigger = credits.stream().filter(c -> c.getNetAmount().signum() < 0).findFirst()
                    .orElse(credits.get(credits.size() - 1));
            check(month.workerId(), month.month(), trigger.getId(), trigger.getCompanyId());
        });
        releasedPay.afterPosting(posted);
    }

    /**
     * Checks one worker's payroll month after a posting changed it (plan §18 AS-62), in the caller's transaction:
     * the posting's pending writes are flushed, the payable net is summed, and below zero with none open an anomaly is
     * raised naming {@code triggeringCreditId} and {@code companyId}; at zero or more with one open, it is resolved by
     * itself. Takes no lock beyond the rows it writes.
     *
     * @param month              the payroll month
     * @param triggeringCreditId the credit whose posting changed the month (named if the anomaly is raised now)
     * @param companyId          that credit's company
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void check(UUID workerId, YearMonth month, UUID triggeringCreditId, UUID companyId) {
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(month, "month");
        Objects.requireNonNull(triggeringCreditId, "triggeringCreditId");
        Objects.requireNonNull(companyId, "companyId");
        // The sum is a native query: it reads only what is in the database, so the posting's new and released credits
        // are written first.
        anomalies.flush();
        LocalDate periodMonth = month.atDay(1);
        BigDecimal net = anomalies.sumPayableNet(workerId, periodMonth);
        Instant now = clock.instant();
        if (net.signum() < 0) {
            anomalies.raiseMonthNetOnce(workerId, companyId, triggeringCreditId, periodMonth, now, details(month, net));
        } else {
            anomalies.resolveOpenMonthNet(workerId, periodMonth, now, resolutionNote(net));
        }
    }

    /**
     * The nightly step (attendance's nightly job calls it): every open MONTH_NET_NEGATIVE and every worker-month with a
     * credit created or changed at or after {@code touchedSince} (a trial's release changes one), read with their
     * payable nets in one query, then raised (below
     * zero with none open; the anomaly names the month's newest payable credit) or resolved (zero or more with one
     * open) as {@link #check} would. It puts right what two postings at the same moment left out of date (no lock is
     * taken).
     */
    @Override
    @Transactional
    public MonthNetRecheck recheck(Instant touchedSince) {
        Objects.requireNonNull(touchedSince, "touchedSince");
        List<MonthNetCandidate> candidates = anomalies.findMonthNetCandidates(touchedSince);
        Instant now = clock.instant();
        int raised = 0;
        int resolved = 0;
        for (MonthNetCandidate candidate : candidates) {
            BigDecimal net = candidate.getPayableNet();
            boolean open = Boolean.TRUE.equals(candidate.getOpenAnomaly());
            LocalDate periodMonth = candidate.getPayrollMonth();
            if (net.signum() < 0 && !open && candidate.getNewestCreditId() != null) {
                raised += anomalies.raiseMonthNetOnce(candidate.getWorkerId(), candidate.getNewestCompanyId(),
                        candidate.getNewestCreditId(), periodMonth, now, details(YearMonth.from(periodMonth), net));
            } else if (net.signum() >= 0 && open) {
                resolved += anomalies.resolveOpenMonthNet(candidate.getWorkerId(), periodMonth, now,
                        resolutionNote(net));
            }
        }
        return new MonthNetRecheck(candidates.size(), raised, resolved);
    }

    /** The anomaly's details (AS-62): the month and how far below zero its net is. */
    static String details(YearMonth month, BigDecimal net) {
        return PayrollAnomaly.fitText("The worker's net pay for " + MONTH_NAME.format(month) + " is "
                + PayText.inr(net.abs()) + " below zero after this credit. It resolves by itself once the month's net"
                + " is back at zero or more.");
    }

    /** The note of an automatic resolve (AS-62): the month's net now. */
    static String resolutionNote(BigDecimal net) {
        return PayrollAnomaly.fitText("Resolved automatically: the month's net is back at " + PayText.inr(net) + ".");
    }

    /** One worker's payroll month. */
    private record WorkerMonth(UUID workerId, YearMonth month) {
    }
}
