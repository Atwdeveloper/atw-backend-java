package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.DeductionType;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Dynamic filtering for the admin deduction list - mirrors {@code PayrollRateSpecifications} exactly. */
final class DeductionSpecifications {

    private DeductionSpecifications() {
    }

    static Specification<WorkerDeduction> hasCompanyId(UUID companyId) {
        return (root, query, cb) -> cb.equal(root.get("companyId"), companyId);
    }

    static Specification<WorkerDeduction> hasWorkerId(UUID workerId) {
        return (root, query, cb) -> cb.equal(root.get("workerId"), workerId);
    }

    static Specification<WorkerDeduction> hasTypes(Set<DeductionType> types) {
        return (root, query, cb) -> root.get("deductionType").in(types);
    }

    static Specification<WorkerDeduction> hasApprovalStatuses(Set<DeductionApprovalStatus> statuses) {
        return (root, query, cb) -> root.get("approvalStatus").in(statuses);
    }

    static Specification<WorkerDeduction> createdBetween(Instant from, Instant to) {
        return (root, query, cb) -> cb.between(root.get("createdAt"), from, to);
    }
}
