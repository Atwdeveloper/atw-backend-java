package in.anytimework.atwbackend.uniform.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface UniformSettingRepository extends JpaRepository<UniformSetting, UUID>, JpaSpecificationExecutor<UniformSetting> {

    boolean existsBySettingTypeAndEffectiveFromAndStatus(UniformSettingType settingType, LocalDate effectiveFrom, ActiveStatus status);

    /** The applicable version as of a date: the latest active row whose effective_from has arrived - same "latest ACTIVE row at or before this date" resolution {@code PayrollRateRepository} uses. */
    Optional<UniformSetting> findFirstBySettingTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            UniformSettingType settingType, ActiveStatus status, LocalDate effectiveFrom);
}
