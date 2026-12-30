package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.ReleasedPayGuard;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.WorkerEarningsRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Payroll's side of the wallet's below-zero rule (wallet v1, slice 3): the one place payroll works out which RELEASED
 * pay a posting or a release lowers and tells the {@link ReleasedPayGuard} (which the wallet implements). Released pay
 * is what a worker can withdraw, so lowering it after part was withdrawn can leave the worker below zero.
 *
 * <ul>
 *   <li><b>An admin's correction</b> ({@link PayrollCorrectionServiceImpl#correctDay}): refused (422) before anything
 *       is saved when it would take the worker below zero ({@link #requireCorrectionKeepsBalance}); the preview shows
 *       the same answer without refusing ({@link #impactOfCorrection}). Only the changes that start RELEASED count
 *       (pay already released, or a Salary day the worker's exit covers): a change to a month not released yet, or to
 *       trial pay, can't lower what the worker can withdraw.</li>
 *   <li><b>Automatic postings</b> ({@link #afterPosting}, from {@link MonthNetCheck#checkPosted}, the last step of every
 *       posting): a worker with a just-posted RELEASED credit below zero is reported, never refused.</li>
 *   <li><b>Releases</b> (a month's release, an exit release): the workers whose PENDING credits add up below zero are
 *       found just before the bulk UPDATE ({@link #loweredByMonthRelease}, {@link #loweredByExitRelease}) and reported
 *       right after it ({@link #afterRelease}).</li>
 * </ul>
 *
 * <p>Reporting a worker who did not actually go below zero costs one balance read and changes nothing, so the tests
 * here may report more workers than strictly needed, never fewer. The guard takes the wallet's per-worker lock last,
 * after every payroll lock (the global lock order).</p>
 */
@Component
public class ReleasedPayWatch {

    /** {@link ReleasedPayGuard#mayHaveFallen} source of a month's release. */
    public static final String MONTH_RELEASE = "MONTH_RELEASE";
    /** {@link ReleasedPayGuard#mayHaveFallen} source of an exit release. */
    public static final String EXIT_RELEASE = "EXIT_RELEASE";

    private static final String RELEASED = PayrollCreditStatus.RELEASED.name();

    private final ReleasedPayGuard guard;
    private final WorkerEarningsRepository workerCredits;
    private final PayrollCreditRepository credits;

    ReleasedPayWatch(ReleasedPayGuard guard, WorkerEarningsRepository workerCredits, PayrollCreditRepository credits) {
        this.guard = guard;
        this.workerCredits = workerCredits;
        this.credits = credits;
    }

    /**
     * The RELEASED net change of each payroll month in a correction: the changes that start RELEASED, summed by month.
     * Empty when none does.
     */
    static Map<YearMonth, BigDecimal> releasedChangeByMonth(CorrectionPreview preview) {
        Map<YearMonth, BigDecimal> byMonth = new TreeMap<>();
        for (CorrectionPreview.CreditCorrection change : preview.corrections()) {
            if (RELEASED.equals(change.status())) {
                byMonth.merge(change.payrollMonth(), change.netChange(), BigDecimal::add);
            }
        }
        return byMonth;
    }

    /**
     * What the correction would do to the worker's balance, or {@code null} when it can't lower it. Read-only.
     */
    public ReleasedPayGuard.BalanceImpact impactOfCorrection(UUID workerId, CorrectionPreview preview) {
        Map<YearMonth, BigDecimal> change = releasedChangeByMonth(preview);
        return lowersAny(change) ? guard.impactOf(workerId, change) : null;
    }

    /**
     * Refuses an admin's correction that would take the worker below zero (422
     * {@code CORRECTION_MAKES_BALANCE_NEGATIVE}). Call it after every payroll lock and before anything is saved.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCorrectionKeepsBalance(UUID workerId, CorrectionPreview preview) {
        Map<YearMonth, BigDecimal> change = releasedChangeByMonth(preview);
        if (lowersAny(change)) {
            guard.requireNotBelowZero(workerId, change);
        }
    }

    /**
     * After a posting, its last step: reports each worker with a just-posted (or just-released) RELEASED credit below
     * zero, named by the first such credit's type. The posting's writes are flushed first, so the wallet reads them.
     *
     * @param posted the credits the posting saved or released
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void afterPosting(Collection<PayrollCredit> posted) {
        Map<UUID, String> sourceByWorker = new LinkedHashMap<>();
        for (PayrollCredit credit : posted) {
            if (credit.getStatus() == PayrollCreditStatus.RELEASED && credit.getNetAmount().signum() < 0) {
                sourceByWorker.putIfAbsent(credit.getWorkerId(), credit.getCreditType().name());
            }
        }
        report(sourceByWorker);
    }

    /**
     * The workers a release of the company's month may take below zero: their PENDING credits in it add up below zero.
     * Call it just before the release's UPDATE, holding the month's exclusive lock.
     */
    public List<UUID> loweredByMonthRelease(UUID companyId, YearMonth month) {
        return workerCredits.findWorkersLoweredByMonthRelease(Objects.requireNonNull(companyId, "companyId"),
                month.atDay(1));
    }

    /**
     * The worker an exit release of the assignment may take below zero (empty when none): some month's PENDING
     * credits it releases add up below zero. Call it just before the release's UPDATE, holding its locks.
     *
     * @param releasedThrough the last day released, or {@code null} for every day
     */
    public List<UUID> loweredByExitRelease(UUID vacancyApplicationId, LocalDate releasedThrough) {
        return workerCredits.findWorkersLoweredByExitRelease(
                Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId"), releasedThrough);
    }

    /**
     * After a release's UPDATE: reports the workers found by {@link #loweredByMonthRelease} or
     * {@link #loweredByExitRelease}.
     *
     * @param source {@link #MONTH_RELEASE} or {@link #EXIT_RELEASE}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void afterRelease(Collection<UUID> workerIds, String source) {
        Map<UUID, String> sourceByWorker = new LinkedHashMap<>();
        workerIds.forEach(id -> sourceByWorker.put(id, source));
        report(sourceByWorker);
    }

    private void report(Map<UUID, String> sourceByWorker) {
        if (sourceByWorker.isEmpty()) {
            return;
        }
        // The wallet's balance read is native SQL: the posting's pending writes go to the database first.
        credits.flush();
        guard.mayHaveFallen(sourceByWorker);
    }

    private static boolean lowersAny(Map<YearMonth, BigDecimal> change) {
        return change.values().stream().anyMatch(net -> net.signum() < 0);
    }
}
