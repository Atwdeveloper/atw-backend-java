package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import org.springframework.data.jpa.domain.Specification;

import java.util.UUID;

final class PayrollAnomalySpecifications {

    private PayrollAnomalySpecifications() {
    }

    static Specification<PayrollAnomaly> hasCompanyId(UUID companyId) {
        return (root, query, cb) -> cb.equal(root.get("companyId"), companyId);
    }

    static Specification<PayrollAnomaly> hasWorkerId(UUID workerId) {
        return (root, query, cb) -> cb.equal(root.get("workerId"), workerId);
    }

    static Specification<PayrollAnomaly> hasAnomalyType(PayrollAnomalyType anomalyType) {
        return (root, query, cb) -> cb.equal(root.get("anomalyType"), anomalyType);
    }

    static Specification<PayrollAnomaly> hasResolved(boolean resolved) {
        return (root, query, cb) -> cb.equal(root.get("resolved"), resolved);
    }
}
