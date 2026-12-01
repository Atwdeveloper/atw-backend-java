package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayrollSettingRepository extends JpaRepository<PayrollSetting, UUID>, JpaSpecificationExecutor<PayrollSetting> {

    /** Matches the partial unique index (ACTIVE rows only) - see V49's migration comment. */
    boolean existsBySettingKeyAndEffectiveFromAndStatus(PayrollSettingKey settingKey, LocalDate effectiveFrom, ActiveStatus status);

    /**
     * The applicable version as of a date: the latest active row whose effective_from has arrived. Used
     * by {@code PayrollRateLookupServiceImpl.getSettingValue} - same resolution rule as
     * {@code PayrollRateRepository#findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc},
     * keyed by {@code settingKey} instead of {@code rateType}.
     */
    Optional<PayrollSetting> findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            PayrollSettingKey settingKey, ActiveStatus status, LocalDate effectiveFrom);

    /**
     * The id of the single current row for EVERY setting key at once - backs the admin "current value per
     * key" listing. Mirrors {@code PayrollRateRepository#findCurrentRateIds} exactly, keyed by
     * {@code setting_key} instead of {@code rate_type}.
     */
    @Query(value = """
            SELECT DISTINCT ON (setting_key) id
            FROM payroll_setting
            WHERE status = 'ACTIVE' AND effective_from <= :asOf
            ORDER BY setting_key, effective_from DESC
            """, nativeQuery = true)
    List<UUID> findCurrentSettingIds(@Param("asOf") LocalDate asOf);
}
