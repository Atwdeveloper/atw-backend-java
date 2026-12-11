package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.domain.Specification;

import java.util.Set;
import java.util.UUID;

/** Dynamic filtering for the admin payroll setting list - mirrors {@link PayrollRateSpecifications} exactly. */
final class PayrollSettingSpecifications {

    private PayrollSettingSpecifications() {
    }

    static Specification<PayrollSetting> hasSettingKey(Set<PayrollSettingKey> settingKeys) {
        return (root, query, cb) -> root.get("settingKey").in(settingKeys);
    }

    static Specification<PayrollSetting> hasStatuses(Set<ActiveStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    static Specification<PayrollSetting> hasIds(Set<UUID> ids) {
        return (root, query, cb) -> root.get("id").in(ids);
    }
}
