package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.credit.application.ReleasedPayWatch;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.domain.ReadCommittedGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * "Release last month" for one company and month (plan §18 AJ-20, AR-4): the month close's first step, its earnings
 * close, which makes the month's Pending Salary pay Released. One routine for every caller, so an admin's release, the
 * all-companies release and the nightly release on billing day behave exactly alike and can race each other safely.
 *
 * <p><b>What a release does.</b> It takes the month's lock exclusively, finds or creates the month's close row and
 * locks it, closes the earnings when the month is still OPEN (recording who did it; {@code null} = the System), and
 * then runs ONE bulk UPDATE that turns every PENDING credit paid in the month into RELEASED (kind MONTH_RELEASE,
 * released now). A month that is already released keeps its first time and actor: the release answers "nothing
 * changed" and moves no credit, so pressing it twice, or two admins and the nightly job at once, is safe.</p>
 *
 * <p><b>Why the UPDATE always runs</b> (plan §18 AR-19). By design a PENDING credit only sits in a month that is OPEN
 * or has no close row: a credit made in a released month starts RELEASED. Should that ever break, the stray credit
 * would make the nightly release pick its month every night without releasing it; running the UPDATE anyway releases
 * it, and the WARN line says it happened. It normally matches nothing, on an index.</p>
 *
 * <p><b>Locking.</b> The exclusive month lock waits for every credit being written into the month (each holds it
 * shared) and makes new ones wait until the release commits. So a credit committed first is PENDING when the UPDATE
 * runs and is released by it, and a credit that waited reads the released month and starts RELEASED: none is left
 * Pending in a released month. That needs READ COMMITTED: under REPEATABLE READ the UPDATE would use a snapshot taken
 * before the lock wait and miss the credits committed meanwhile, so such a call is refused before any lock is taken.</p>
 */
@Component
class MonthReleaser {

    private static final Logger log = LoggerFactory.getLogger(MonthReleaser.class);

    /** The audit name of an automatic release (the JPA auditing convention: an admin id, or "system"). */
    static final String SYSTEM_AUDITOR = "system";

    private final PayrollMonthCloseRepository monthCloses;
    private final PayrollCreditRepository credits;
    private final ReleasedPayWatch releasedPay;
    private final Clock clock;
    private final TransactionTemplate newTransaction;

    MonthReleaser(PayrollMonthCloseRepository monthCloses, PayrollCreditRepository credits,
                  ReleasedPayWatch releasedPay, Clock clock, PlatformTransactionManager transactionManager) {
        this.monthCloses = monthCloses;
        this.credits = credits;
        this.releasedPay = releasedPay;
        this.clock = clock;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Releases the company's month in the caller's transaction (see the class Javadoc). The caller has checked that
     * the company exists and the month has ended.
     *
     * @param adminIdOrNull the admin who pressed Release, or {@code null} for the System (the nightly job)
     * @throws IllegalStateException when called inside a REPEATABLE READ or SERIALIZABLE transaction
     */
    MonthReleaseOutcome release(UUID companyId, YearMonth month, UUID adminIdOrNull) {
        ReadCommittedGuard.requireAtMostReadCommitted("A month release");
        PayrollMonthClose close = lockedFindOrCreate(companyId, month);
        PayrollMonthCloseState before = close.getState();
        Instant now = clock.instant();
        boolean changed = false;
        if (before == PayrollMonthCloseState.OPEN) {
            close.closeEarnings(now, adminIdOrNull);
            close = monthCloses.save(close);
            changed = true;
        }
        // Wallet slice 3: the workers whose Pending pay of the month adds up below zero, found before it is released.
        List<UUID> lowered = releasedPay.loweredByMonthRelease(companyId, month);
        int released = credits.releasePendingOfMonth(companyId, month.atDay(1), now,
                adminIdOrNull == null ? SYSTEM_AUDITOR : adminIdOrNull.toString());
        releasedPay.afterRelease(lowered, ReleasedPayWatch.MONTH_RELEASE);
        if (!changed && released > 0) {
            log.warn("Month {} of company {} was already {} but still had {} Pending credit(s); released them now "
                    + "(they should have started Released).", month, companyId, before, released);
        }
        if (changed || released > 0) {
            log.info("Released {} for company {}: {} credit(s) ({})", month, companyId, released,
                    adminIdOrNull == null ? "automatic" : "manual by admin " + adminIdOrNull);
        }
        return new MonthReleaseOutcome(close, changed, released);
    }

    /**
     * {@link #release} in a transaction of its own (REQUIRES_NEW, the database's READ COMMITTED), committed before this
     * returns: the all-companies and nightly releases run each company-month like this, so each lock is held briefly
     * and one failure never undoes the others.
     */
    MonthReleaseOutcome releaseInNewTransaction(UUID companyId, YearMonth month, UUID adminIdOrNull) {
        return newTransaction.execute(status -> release(companyId, month, adminIdOrNull));
    }

    /**
     * Takes the exclusive (company, month) lock BEFORE the find-or-create below (see
     * {@link PayrollMonthCloseRepository#lockMonthForClose}): without it, two first-ever releases of the same company
     * and month could both miss the lookup and both insert, and the loser would fail on
     * {@code uq_payroll_month_close_company_period} instead of simply finding the winner's row. The same lock, held
     * shared by every credit being written into the month, keeps the credits and the release apart (AJ-17).
     */
    private PayrollMonthClose lockedFindOrCreate(UUID companyId, YearMonth month) {
        monthCloses.lockMonthForClose(companyId, month);
        PayrollMonthClose monthClose = monthCloses.findByCompanyIdAndPeriodMonth(companyId, month.atDay(1))
                .orElseGet(() -> monthCloses.save(new PayrollMonthClose(companyId, month)));
        return monthCloses.findByIdForUpdate(monthClose.getId())
                .orElseThrow(() -> new IllegalStateException(
                        "PayrollMonthClose " + monthClose.getId() + " vanished mid-transaction"));
    }

    /**
     * What one release did.
     *
     * @param close           the month's close row after the release (EARNINGS_CLOSED or FULLY_CLOSED)
     * @param changed         {@code true} when this release closed the month's earnings (it was OPEN or had no row)
     * @param creditsReleased how many PENDING credits became RELEASED
     */
    record MonthReleaseOutcome(PayrollMonthClose close, boolean changed, int creditsReleased) {
    }
}
