package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.MonthReleaser.MonthReleaseOutcome;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSalaryReleaseService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryReleaseRun;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.CompanyMonth;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * The nightly Salary release (plan §18 AJ-20, AR-8; see {@link PayrollSalaryReleaseService} for what is due). Each due
 * company-month goes through {@link MonthReleaser#releaseInNewTransaction} with the System as the releaser, exactly
 * as an admin's "Release last month" does it, so the two can race safely.
 *
 * <p>No state of its own: what is due is worked out from the credits and the month closes every night, so a night
 * that failed or didn't run is simply caught up by the next one.</p>
 */
@Service
class PayrollSalaryReleaseServiceImpl implements PayrollSalaryReleaseService {

    private static final Logger log = LoggerFactory.getLogger(PayrollSalaryReleaseServiceImpl.class);

    private final PayrollSettingLookup settings;
    private final PayrollCreditRepository credits;
    private final MonthReleaser releaser;

    PayrollSalaryReleaseServiceImpl(PayrollSettingLookup settings, PayrollCreditRepository credits,
                                    MonthReleaser releaser) {
        this.settings = settings;
        this.credits = credits;
        this.releaser = releaser;
    }

    @Override
    public SalaryReleaseRun releaseDue(LocalDate today) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The Salary release runs each company-month in its own transaction; "
                    + "call it outside any transaction.");
        }
        int billingDay;
        try {
            billingDay = settings.getNumber(PayrollSettingKey.BILLING_DAY, today).intValue();
        } catch (PayrollRateNotConfiguredException e) {
            log.warn("Salary release skipped: {}", e.getMessage());
            return SalaryReleaseRun.skippedRun();
        }
        YearMonth releasedThrough = releasedThrough(today, billingDay);

        int monthsReleased = 0;
        int creditsReleased = 0;
        int failed = 0;
        for (CompanyMonth due : credits.findCompanyMonthsDueForRelease(releasedThrough.atDay(1))) {
            YearMonth month = YearMonth.from(due.getPayrollMonth());
            try {
                MonthReleaseOutcome outcome = releaser.releaseInNewTransaction(due.getCompanyId(), month, null);
                if (outcome.changed() || outcome.creditsReleased() > 0) {
                    monthsReleased++;
                }
                creditsReleased += outcome.creditsReleased();
            } catch (ApplicationException e) {
                failed++;
                log.warn("Salary release of {} failed for company {}: {}", month, due.getCompanyId(),
                        e.getMessage());
            } catch (RuntimeException e) {
                failed++;
                log.error("Salary release of {} failed for company {}", month, due.getCompanyId(), e);
            }
        }
        return new SalaryReleaseRun(false, releasedThrough, monthsReleased, creditsReleased, failed);
    }

    /**
     * The last month that is due on {@code today}: the previous month once today is on or after the Billing day,
     * otherwise the month before that (with Billing day 5: on 4 Jan, November; from 5 Jan, December).
     */
    static YearMonth releasedThrough(LocalDate today, int billingDay) {
        YearMonth previous = YearMonth.from(today).minusMonths(1);
        return today.getDayOfMonth() >= billingDay ? previous : previous.minusMonths(1);
    }
}
