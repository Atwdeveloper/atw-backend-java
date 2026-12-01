package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayComponentStatutoryMapping;
import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.domain.Specification;

import java.util.Set;
import java.util.UUID;

/** Dynamic filtering for the admin statutory-mapping list - mirrors {@link PayrollRateSpecifications}'s shape. */
final class PayComponentStatutoryMappingSpecifications {

    private PayComponentStatutoryMappingSpecifications() {
    }

    static Specification<PayComponentStatutoryMapping> hasPayComponentIds(Set<UUID> payComponentIds) {
        return (root, query, cb) -> root.get("payComponentId").in(payComponentIds);
    }

    static Specification<PayComponentStatutoryMapping> hasStatutoryHeads(Set<StatutoryHead> statutoryHeads) {
        return (root, query, cb) -> root.get("statutoryHead").in(statutoryHeads);
    }

    static Specification<PayComponentStatutoryMapping> hasStatuses(Set<ActiveStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    static Specification<PayComponentStatutoryMapping> hasIds(Set<UUID> ids) {
        return (root, query, cb) -> root.get("id").in(ids);
    }
}
