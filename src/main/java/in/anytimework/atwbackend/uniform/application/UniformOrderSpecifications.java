package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.uniform.domain.UniformOrder;
import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;
import org.springframework.data.jpa.domain.Specification;

import java.util.Set;
import java.util.UUID;

final class UniformOrderSpecifications {

    private UniformOrderSpecifications() {
    }

    static Specification<UniformOrder> hasWorkerId(UUID workerId) {
        return (root, query, cb) -> cb.equal(root.get("workerId"), workerId);
    }

    static Specification<UniformOrder> hasStatuses(Set<UniformOrderStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }
}
