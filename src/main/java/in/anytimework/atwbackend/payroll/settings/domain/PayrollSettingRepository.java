package in.anytimework.atwbackend.payroll.settings.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayrollSettingRepository extends JpaRepository<PayrollSetting, UUID> {

    /** The live row in force on {@code date}: the latest one whose date is on or before it. */
    Optional<PayrollSetting> findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            PayrollSettingKey key, PayrollSettingStatus status, LocalDate date);

    /** The live rows scheduled after {@code date}, nearest first. */
    List<PayrollSetting> findBySettingKeyAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
            PayrollSettingKey key, PayrollSettingStatus status, LocalDate date);

    /**
     * Every live row of the given keys (a few dozen rows), for the settings list and the cross-key checks. Callers pass
     * every key this version knows ({@code EnumSet.allOf}), so a row of a key added by a later migration is never
     * loaded: mapping its unknown name onto {@link PayrollSettingKey} would fail and break every settings screen of an
     * older app version still running during a deploy or after a rollback (payroll redesign step 1h-4).
     */
    List<PayrollSetting> findByStatusAndSettingKeyInOrderByEffectiveFromAsc(PayrollSettingStatus status,
                                                                           Collection<PayrollSettingKey> keys);

    /** One key's whole history, newest date first, cancelled rows included. */
    List<PayrollSetting> findBySettingKeyOrderByEffectiveFromDescCreatedAtDesc(PayrollSettingKey key);

    /**
     * Takes a Postgres transaction-scoped advisory lock ({@code pg_advisory_xact_lock}). Every settings write takes
     * the same key, so two Super Admins scheduling changes at once run one after the other and the checks that read
     * other rows (one live row per date, the grace period's minimum ≤ default ≤ maximum) stay correct. Released at
     * COMMIT or ROLLBACK.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void acquireWriteLock(@Param("key") long key);
}
