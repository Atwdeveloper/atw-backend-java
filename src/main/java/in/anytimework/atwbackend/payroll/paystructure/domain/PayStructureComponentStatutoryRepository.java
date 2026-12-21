package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayStructureComponentStatutoryRepository extends JpaRepository<PayStructureComponentStatutory, UUID> {

    /** The statutory ticks of many component rows (a whole version) in one query: query 3 of the 4 that load a version. */
    List<PayStructureComponentStatutory> findByPayStructureComponentIdIn(Collection<UUID> payStructureComponentIds);

    /**
     * Deletes the ticks of one component row at once, BEFORE inserting the new ticks (design §5's Hibernate trap).
     * Flushes pending changes first; does not clear the persistence context (entities of deleted rows go stale).
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from PayStructureComponentStatutory t where t.payStructureComponentId = :payStructureComponentId")
    int deleteByComponentRowId(@Param("payStructureComponentId") UUID payStructureComponentId);

    /** Deletes the ticks of every component row of one version at once (Copy, Discard). */
    @Modifying(flushAutomatically = true)
    @Query("delete from PayStructureComponentStatutory t where t.payStructureComponentId in"
            + " (select r.id from PayStructureComponent r where r.payStructureVersionId = :payStructureVersionId)")
    int deleteByVersionId(@Param("payStructureVersionId") UUID payStructureVersionId);
}
