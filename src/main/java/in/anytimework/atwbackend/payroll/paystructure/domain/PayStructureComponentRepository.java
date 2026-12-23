package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayStructureComponentRepository extends JpaRepository<PayStructureComponent, UUID> {

    /** Every component row of one version: query 1 of the 4 that load a version (design §4.3). */
    List<PayStructureComponent> findByPayStructureVersionId(UUID payStructureVersionId);

    /** One identity's row in one version, if the version has it. */
    Optional<PayStructureComponent> findByPayStructureVersionIdAndPayComponentId(UUID payStructureVersionId,
                                                                                 UUID payComponentId);

    /**
     * Every name every identity of the structure had in every version of {@code state}, oldest version first, in
     * one query. Prefer {@link #findActiveNameHistory}.
     */
    @Query("select new in.anytimework.atwbackend.payroll.paystructure.domain.ComponentNameHistory("
            + "r.payComponentId, v.versionNo, r.name)"
            + " from PayStructureComponent r, PayStructureVersion v"
            + " where r.payStructureVersionId = v.id and v.payStructureId = :payStructureId and v.state = :state"
            + " order by v.versionNo, r.section, r.displayOrder")
    List<ComponentNameHistory> findNameHistory(@Param("payStructureId") UUID payStructureId,
                                               @Param("state") PayStructureVersionState state);

    /**
     * The name history of the structure's ACTIVE versions, never the draft (design §6.2 {@code HistoricName}): the
     * draft is always the version under check.
     */
    default List<ComponentNameHistory> findActiveNameHistory(UUID payStructureId) {
        return findNameHistory(payStructureId, PayStructureVersionState.ACTIVE);
    }

    /**
     * Deletes every component row of one version at once (Copy, Discard). Run it AFTER the rows' base items and
     * ticks are gone, and BEFORE inserting replacements. See design §5's Hibernate trap: a bulk DELETE runs
     * immediately, while {@code deleteAll(...)} would wait for the flush, where Hibernate runs INSERTs before
     * DELETEs and could break a unique key.
     *
     * <p>It flushes pending changes first and does not clear the persistence context: an entity of a deleted row that
     * was loaded earlier is stale afterwards, so don't reuse it.</p>
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from PayStructureComponent r where r.payStructureVersionId = :payStructureVersionId")
    int deleteByVersionId(@Param("payStructureVersionId") UUID payStructureVersionId);
}
