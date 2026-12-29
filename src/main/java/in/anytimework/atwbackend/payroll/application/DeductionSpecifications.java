package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Dynamic filtering for the admin deduction list. */
final class DeductionSpecifications {

    private DeductionSpecifications() {
    }

    static Specification<WorkerDeduction> hasCompanyId(UUID companyId) {
        return (root, query, cb) -> cb.equal(root.get("companyId"), companyId);
    }

    static Specification<WorkerDeduction> hasWorkerId(UUID workerId) {
        return (root, query, cb) -> cb.equal(root.get("workerId"), workerId);
    }

    static Specification<WorkerDeduction> hasTypeIds(Set<UUID> typeIds) {
        return (root, query, cb) -> root.get("deductionTypeId").in(typeIds);
    }

    static Specification<WorkerDeduction> hasApprovalStatuses(Set<DeductionApprovalStatus> statuses) {
        return (root, query, cb) -> root.get("approvalStatus").in(statuses);
    }

    static Specification<WorkerDeduction> hasAssignmentIdIn(Collection<UUID> assignmentIds) {
        return (root, query, cb) -> assignmentIds.isEmpty()
                ? cb.disjunction()
                : root.get("vacancyApplicationId").in(assignmentIds);
    }

    static Specification<WorkerDeduction> createdBetween(Instant from, Instant to) {
        return (root, query, cb) -> cb.between(root.get("createdAt"), from, to);
    }
}
