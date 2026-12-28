package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerCommissionRule;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.domain.Specification;

import java.util.Set;

/** Dynamic filters for the admin commission-rule list - same shape as {@code DressTypeSpecifications}. */
final class PartnerCommissionRuleSpecifications {

    private PartnerCommissionRuleSpecifications() {
    }

    static Specification<PartnerCommissionRule> hasStatuses(Set<ActiveStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    static Specification<PartnerCommissionRule> nameContains(String search) {
        return (root, query, cb) -> cb.like(cb.lower(root.get("name")), "%" + search.strip().toLowerCase() + "%");
    }
}
