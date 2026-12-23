package in.anytimework.atwbackend.payroll.statutory.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface DesignationStatutorySettingRepository extends JpaRepository<DesignationStatutorySetting, UUID> {

    /** One designation's rows (a handful), oldest date first; cancelled rows included for the history. */
    List<DesignationStatutorySetting> findByDesignationIdOrderByEffectiveFromAscCreatedAtAsc(UUID designationId);

    /** The code of each category this designation has switched OFF on {@code date}: the newest live row per category. */
    @Query(value = """
            SELECT c.code
              FROM (SELECT DISTINCT ON (s.statutory_category_id) s.statutory_category_id, s.enabled
                      FROM designation_statutory_setting s
                     WHERE s.designation_id = :designationId AND s.status = 'ACTIVE' AND s.effective_from <= :date
                     ORDER BY s.statutory_category_id, s.effective_from DESC) newest
              JOIN statutory_category c ON c.id = newest.statutory_category_id
             WHERE NOT newest.enabled
            """, nativeQuery = true)
    List<String> findOffCategoryCodes(@Param("designationId") UUID designationId, @Param("date") LocalDate date);

    /**
     * Serialises switch changes for one designation (the key is derived from its id), held until the transaction
     * ends. The partial unique index is the database backstop for "one live row per category and date".
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void acquireWriteLock(@Param("key") long key);
}
