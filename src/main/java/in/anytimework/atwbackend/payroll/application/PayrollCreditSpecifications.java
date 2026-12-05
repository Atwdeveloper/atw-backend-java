package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditStatus;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

final class PayrollCreditSpecifications {

    private PayrollCreditSpecifications() {
    }

    static Specification<PayrollCredit> hasCompanyId(UUID companyId) {
        return (root, query, cb) -> cb.equal(root.get("companyId"), companyId);
    }

    static Specification<PayrollCredit> hasWorkerId(UUID workerId) {
        return (root, query, cb) -> cb.equal(root.get("workerId"), workerId);
    }

    static Specification<PayrollCredit> hasVacancyApplicationId(UUID vacancyApplicationId) {
        return (root, query, cb) -> cb.equal(root.get("vacancyApplicationId"), vacancyApplicationId);
    }

    static Specification<PayrollCredit> hasCreditTypes(Set<CreditType> creditTypes) {
        return (root, query, cb) -> root.get("creditType").in(creditTypes);
    }

    static Specification<PayrollCredit> hasStatuses(Set<PayrollCreditStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    static Specification<PayrollCredit> creditDateBetween(LocalDate from, LocalDate to) {
        return (root, query, cb) -> cb.between(root.get("creditDate"), from, to);
    }
}
