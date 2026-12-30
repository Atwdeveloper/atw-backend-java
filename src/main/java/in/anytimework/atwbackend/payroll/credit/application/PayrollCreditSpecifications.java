package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/** The admin credit list's filters, one {@link Specification} each ({@link PayrollCreditQueryService#list}). */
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

    /** Trial-window credits ({@code true}) or the others ({@code false}). */
    static Specification<PayrollCredit> isTrial(boolean trial) {
        return (root, query, cb) -> cb.equal(root.get("trial"), trial);
    }

    static Specification<PayrollCredit> creditDateBetween(LocalDate from, LocalDate to) {
        return (root, query, cb) -> cb.between(root.get("creditDate"), from, to);
    }

    static Specification<PayrollCredit> creditDateOnOrAfter(LocalDate from) {
        return (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("creditDate"), from);
    }

    static Specification<PayrollCredit> creditDateOnOrBefore(LocalDate to) {
        return (root, query, cb) -> cb.lessThanOrEqualTo(root.get("creditDate"), to);
    }

    /** Credits with a minimum-wage top-up above 0 ({@code true}) or the others ({@code false}); step 2g. */
    static Specification<PayrollCredit> isToppedUp(boolean toppedUp) {
        return (root, query, cb) -> toppedUp
                ? cb.greaterThan(root.get("minWageTopUp"), BigDecimal.ZERO)
                : cb.lessThanOrEqualTo(root.get("minWageTopUp"), BigDecimal.ZERO);
    }

    /** Credits flagged below the minimum wage ({@code true}) or the others ({@code false}); step 2g. */
    static Specification<PayrollCredit> isBelowMinimumWage(boolean below) {
        return (root, query, cb) -> cb.equal(root.get("belowMinimumWage"), below);
    }

    /** The credits paid in one payroll month, given as its 1st (how {@code payroll_credit.payroll_month} stores it). */
    static Specification<PayrollCredit> hasPayrollMonth(LocalDate payrollMonth) {
        return (root, query, cb) -> cb.equal(root.get("payrollMonth"), payrollMonth);
    }
}
