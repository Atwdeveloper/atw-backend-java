package in.anytimework.atwbackend.payroll.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Read access to the old statutory mappings ({@code legacy_pay_component_statutory_mapping}), used only by
 * {@code PayComponentLookupServiceImpl}. Deleted in payroll redesign step 1f.
 */
public interface LegacyPayComponentStatutoryMappingRepository
        extends JpaRepository<LegacyPayComponentStatutoryMapping, UUID> {

    /**
     * The id of the single current row for EVERY (component, head) pair at once - backs
     * {@code PayComponentLookupServiceImpl.wageBaseExcludedComponentCodes} (which then filters the resolved
     * rows by head/excluded in Java - the "excluded" flag belongs to whichever row is CURRENT for that pair, so
     * it cannot be pushed into this WHERE clause without first resolving which row that is). Mirrors
     * {@code MinimumWageRateRepository#findCurrentRateIds}, {@code DISTINCT ON} two columns for the same
     * two-dimension reason. Native SQL, so it names the table directly: V69 renamed it to
     * {@code legacy_pay_component_statutory_mapping}, and this text had to follow (JPQL would have followed the
     * entity automatically).
     */
    @Query(value = """
            SELECT DISTINCT ON (pay_component_id, statutory_head) id
            FROM legacy_pay_component_statutory_mapping
            WHERE status = 'ACTIVE' AND effective_from <= :asOf
            ORDER BY pay_component_id, statutory_head, effective_from DESC
            """, nativeQuery = true)
    List<UUID> findCurrentMappingIds(@Param("asOf") LocalDate asOf);
}
