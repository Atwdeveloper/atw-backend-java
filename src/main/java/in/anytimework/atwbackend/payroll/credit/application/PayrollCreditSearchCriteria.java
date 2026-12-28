package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Set;
import java.util.UUID;

/**
 * The filters of the admin credit list. Every filter is optional; {@code null} (or an empty set) means "don't filter".
 *
 * @param statuses       the money states to list: HELD, PENDING, RELEASED, FORFEITED (any of them)
 * @param trial          {@code true} = only trial-window credits, {@code false} = only the others
 * @param creditDateFrom the first credit date (work date) to include (on its own: from this date on)
 * @param creditDateTo   the last credit date (work date) to include (on its own: up to this date)
 * @param payrollMonth   only the credits paid in this month, whatever their work date (plan §18 AJ-17, AL-9); it can
 *                       be combined with the work-date bounds
 */
public record PayrollCreditSearchCriteria(
        UUID companyId,
        UUID workerId,
        UUID vacancyApplicationId,
        Set<CreditType> creditTypes,
        Set<PayrollCreditStatus> statuses,
        Boolean trial,
        LocalDate creditDateFrom,
        LocalDate creditDateTo,
        YearMonth payrollMonth
) {
}
