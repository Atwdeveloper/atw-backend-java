package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface PayComponentRepository extends JpaRepository<PayComponent, UUID> {

    /** Every identity of one structure (a few dozen rows at most). */
    List<PayComponent> findByPayStructureId(UUID payStructureId);

    /** Identities by id, in one query. */
    List<PayComponent> findByIdIn(Collection<UUID> ids);

    /**
     * Deletes the structure's identities that no version row uses any more (design §5 "Orphan identities"), e.g. the
     * components created only in a discarded draft (D20). Runs at once as one DELETE, child-first after the version
     * rows were deleted. An identity still named in some base item is kept too: deleting it would break that base
     * item's foreign key, and a base item always belongs to a version row that is being kept.
     *
     * <p>Like every bulk DELETE in this package it flushes pending changes first and does not clear the persistence
     * context: an entity of a deleted row that was loaded earlier is stale afterwards, so don't reuse it.</p>
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from PayComponent pc where pc.payStructureId = :payStructureId"
            + " and not exists (select r.id from PayStructureComponent r where r.payComponentId = pc.id)"
            + " and not exists (select b.id from PayComponentBaseItem b where b.basePayComponentId = pc.id)")
    int deleteOrphans(@Param("payStructureId") UUID payStructureId);

    /** How many rows this identity has in ACTIVE versions; see {@link #existsInActiveVersion}. */
    @Query("select count(r) from PayStructureComponent r, PayStructureVersion v"
            + " where r.payStructureVersionId = v.id and r.payComponentId = :componentId and v.state = :state")
    long countRowsInVersionsOfState(@Param("componentId") UUID componentId, @Param("state") PayStructureVersionState state);

    /** Whether the identity is in any activated version, so it can't be deleted any more, only made inactive (design D8). */
    default boolean existsInActiveVersion(UUID componentId) {
        return countRowsInVersionsOfState(componentId, PayStructureVersionState.ACTIVE) > 0;
    }

    /**
     * The ids of the structure's identities that have a row in some version of {@code state}; see
     * {@link #findIdsInActiveVersions}.
     */
    @Query("select distinct r.payComponentId from PayStructureComponent r, PayStructureVersion v"
            + " where r.payStructureVersionId = v.id and v.payStructureId = :payStructureId and v.state = :state")
    List<UUID> findIdsInVersionsOfState(@Param("payStructureId") UUID payStructureId,
                                        @Param("state") PayStructureVersionState state);

    /**
     * {@link #existsInActiveVersion} for a whole structure in ONE query: the version view marks every component
     * "can be deleted" or not (design D8), and asking per component would be one query per row.
     */
    default Set<UUID> findIdsInActiveVersions(UUID payStructureId) {
        return new HashSet<>(findIdsInVersionsOfState(payStructureId, PayStructureVersionState.ACTIVE));
    }
}
