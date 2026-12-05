package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditStatus;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

public record PayrollCreditSearchCriteria(
        UUID companyId,
        UUID workerId,
        UUID vacancyApplicationId,
        Set<CreditType> creditTypes,
        Set<PayrollCreditStatus> statuses,
        LocalDate creditDateFrom,
        LocalDate creditDateTo
) {
}
