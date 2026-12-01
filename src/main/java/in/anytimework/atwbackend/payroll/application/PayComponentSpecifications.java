package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayComponent;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.domain.Specification;

import java.util.Set;

/** Dynamic filtering for the admin pay component list - mirrors {@code IndustrySpecifications}'s shape (free-text name match, not {@code PayrollRateSpecifications}'s type-only shape). */
final class PayComponentSpecifications {

    private PayComponentSpecifications() {
    }

    static Specification<PayComponent> hasStatuses(Set<ActiveStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    /** Case-insensitive substring match against {@code code} OR {@code name}. */
    static Specification<PayComponent> codeOrNameContains(String search) {
        String pattern = "%" + search.toLowerCase() + "%";
        return (root, query, cb) -> cb.or(
                cb.like(cb.lower(root.get("code")), pattern),
                cb.like(cb.lower(root.get("name")), pattern));
    }
}
