package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollRate;
import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.domain.Specification;

import java.util.Set;
import java.util.UUID;

/** Dynamic filtering for the admin payroll rate list - mirrors {@code MinimumWageRateSpecifications} exactly. */
final class PayrollRateSpecifications {

    private PayrollRateSpecifications() {
    }

    static Specification<PayrollRate> hasRateType(Set<PayrollRateType> rateTypes) {
        return (root, query, cb) -> root.get("rateType").in(rateTypes);
    }

    static Specification<PayrollRate> hasStatuses(Set<ActiveStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    /** Restricts to a specific, already-resolved id set - e.g. the current-per-type ids from {@link in.anytimework.atwbackend.payroll.domain.PayrollRateRepository#findCurrentRateIds}. */
    static Specification<PayrollRate> hasIds(Set<UUID> ids) {
        return (root, query, cb) -> root.get("id").in(ids);
    }
}
