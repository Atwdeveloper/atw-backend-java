package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.shared.api.BulkActionFailure;

import java.time.YearMonth;
import java.util.List;

/**
 * What "Release last month" for every company did ({@link PayrollMonthCloseService#closeEarningsForAllCompanies}).
 *
 * @param companiesReleased        the companies whose month this call released
 * @param companiesAlreadyReleased the companies whose month was already released (or fully closed) before the call
 * @param creditsReleased          how many PENDING credits became RELEASED, over every company
 * @param failures                 one per company that failed, with the reason (the others were still released)
 */
public record MonthReleaseAllView(
        YearMonth yearMonth,
        int companiesReleased,
        int companiesAlreadyReleased,
        int creditsReleased,
        List<BulkActionFailure> failures
) {
}
