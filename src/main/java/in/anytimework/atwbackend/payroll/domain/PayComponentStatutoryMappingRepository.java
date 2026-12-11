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

public interface PayComponentStatutoryMappingRepository
        extends JpaRepository<PayComponentStatutoryMapping, UUID>, JpaSpecificationExecutor<PayComponentStatutoryMapping> {

    /** Matches the partial unique index (ACTIVE rows only) - see V49's migration comment. */
    boolean existsByPayComponentIdAndStatutoryHeadAndEffectiveFromAndStatus(
            UUID payComponentId, StatutoryHead statutoryHead, LocalDate effectiveFrom, ActiveStatus status);

    /**
     * The applicable version as of a date for one (component, head) pair. Mirrors
     * {@code MinimumWageRateRepository}'s two-dimension resolution method exactly, keyed by
     * ({@code payComponentId}, {@code statutoryHead}) instead of ({@code stateId}, {@code skillCategoryId}).
     */
    Optional<PayComponentStatutoryMapping> findFirstByPayComponentIdAndStatutoryHeadAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            UUID payComponentId, StatutoryHead statutoryHead, ActiveStatus status, LocalDate effectiveFrom);

    /**
     * The id of the single current row for EVERY (component, head) pair at once - backs both the admin
     * "current mapping" listing and {@code PayComponentLookupServiceImpl.wageBaseExcludedComponentCodes}
     * (which then filters the resolved rows by head/excluded in Java - the "excluded" flag belongs to
     * whichever row is CURRENT for that pair, so it cannot be pushed into this WHERE clause without first
     * resolving which row that is). Mirrors {@code MinimumWageRateRepository#findCurrentRateIds} exactly,
     * {@code DISTINCT ON} two columns for the same two-dimension reason.
     */
    @Query(value = """
            SELECT DISTINCT ON (pay_component_id, statutory_head) id
            FROM pay_component_statutory_mapping
            WHERE status = 'ACTIVE' AND effective_from <= :asOf
            ORDER BY pay_component_id, statutory_head, effective_from DESC
            """, nativeQuery = true)
    List<UUID> findCurrentMappingIds(@Param("asOf") LocalDate asOf);
}
