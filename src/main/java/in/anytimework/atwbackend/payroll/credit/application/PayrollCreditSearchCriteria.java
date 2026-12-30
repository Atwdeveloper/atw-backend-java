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
 * @param toppedUp       {@code true} = only credits with a minimum-wage top-up above 0, {@code false} = only the
 *                       others (step 2g, plan §18 BA)
 * @param belowMinimumWage {@code true} = only credits flagged below the minimum wage (a Piece Rate day not topped up),
 *                       {@code false} = only the others (step 2g)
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
        YearMonth payrollMonth,
        Boolean toppedUp,
        Boolean belowMinimumWage
) {

    /** The filters without the two minimum-wage ones (step 2g). */
    public PayrollCreditSearchCriteria(UUID companyId, UUID workerId, UUID vacancyApplicationId,
                                       Set<CreditType> creditTypes, Set<PayrollCreditStatus> statuses, Boolean trial,
                                       LocalDate creditDateFrom, LocalDate creditDateTo, YearMonth payrollMonth) {
        this(companyId, workerId, vacancyApplicationId, creditTypes, statuses, trial, creditDateFrom, creditDateTo,
                payrollMonth, null, null);
    }
}
