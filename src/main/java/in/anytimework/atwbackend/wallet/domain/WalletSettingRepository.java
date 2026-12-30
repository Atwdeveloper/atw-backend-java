package in.anytimework.atwbackend.wallet.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WalletSettingRepository extends JpaRepository<WalletSetting, UUID> {

    /** The live row in force on {@code date}: the latest one whose date is on or before it. */
    Optional<WalletSetting> findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            WalletSettingKey key, WalletSettingStatus status, LocalDate date);

    /** The live rows scheduled after {@code date}, nearest first. */
    List<WalletSetting> findBySettingKeyAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
            WalletSettingKey key, WalletSettingStatus status, LocalDate date);

    /**
     * Every live row of the given keys (a handful of rows), for the settings list. Callers pass every key this version
     * knows ({@code EnumSet.allOf}), so a row of a key added by a later migration is never loaded: mapping its unknown
     * name onto {@link WalletSettingKey} would fail and break the settings screen of an older app version still
     * running during a deploy or after a rollback (the lesson of payroll's V81).
     */
    List<WalletSetting> findByStatusAndSettingKeyInOrderByEffectiveFromAsc(WalletSettingStatus status,
                                                                         Collection<WalletSettingKey> keys);

    /** One key's whole history, newest date first, cancelled rows included. */
    List<WalletSetting> findBySettingKeyOrderByEffectiveFromDescCreatedAtDesc(WalletSettingKey key);

    /**
     * Takes a Postgres transaction-scoped advisory lock ({@code pg_advisory_xact_lock}). Every settings write takes
     * the same key, so two Super Admins scheduling or cancelling changes at once run one after the other and the checks
     * that read other rows (one live row per date, "not the value already in force") stay correct. Released at COMMIT
     * or ROLLBACK.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void acquireWriteLock(@Param("key") long key);
}
