package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayComponentBaseItemRepository extends JpaRepository<PayComponentBaseItem, UUID> {

    /** The base items of many component rows (a whole version) in one query: query 2 of the 4 that load a version. */
    List<PayComponentBaseItem> findByPayStructureComponentIdIn(Collection<UUID> payStructureComponentIds);

    /** The reverse lookup: every base item, in any version, that names this identity as a base. */
    List<PayComponentBaseItem> findByBasePayComponentId(UUID basePayComponentId);

    /**
     * Deletes the base items of one component row at once, BEFORE inserting its new ticks on Save (design §5's
     * Hibernate trap: with {@code deleteAll(...)} the DELETEs would wait for the flush, which runs INSERTs first, and
     * the unique key (row, base) could break). Like every bulk DELETE in this package it flushes pending changes
     * first and does not clear the persistence context: an entity of a deleted row loaded earlier is stale afterwards.
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from PayComponentBaseItem b where b.payStructureComponentId = :payStructureComponentId")
    int deleteByComponentRowId(@Param("payStructureComponentId") UUID payStructureComponentId);

    /** Deletes the base items of every component row of one version at once (Copy, Discard: the first child step). */
    @Modifying(flushAutomatically = true)
    @Query("delete from PayComponentBaseItem b where b.payStructureComponentId in"
            + " (select r.id from PayStructureComponent r where r.payStructureVersionId = :payStructureVersionId)")
    int deleteByVersionId(@Param("payStructureVersionId") UUID payStructureVersionId);
}
