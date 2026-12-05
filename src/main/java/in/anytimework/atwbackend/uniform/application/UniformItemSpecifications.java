package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.uniform.domain.UniformItem;
import org.springframework.data.jpa.domain.Specification;

import java.util.Set;
import java.util.UUID;

final class UniformItemSpecifications {

    private UniformItemSpecifications() {
    }

    static Specification<UniformItem> hasDressTypeId(Set<UUID> dressTypeIds) {
        return (root, query, cb) -> root.get("dressTypeId").in(dressTypeIds);
    }

    static Specification<UniformItem> hasStatuses(Set<ActiveStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    static Specification<UniformItem> nameContains(String search) {
        return (root, query, cb) -> cb.like(cb.lower(root.get("name")), "%" + search.toLowerCase() + "%");
    }
}
