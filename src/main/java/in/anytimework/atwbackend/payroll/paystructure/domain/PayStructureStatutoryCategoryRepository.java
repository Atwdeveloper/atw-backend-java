package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface PayStructureStatutoryCategoryRepository extends JpaRepository<PayStructureStatutoryCategory, UUID> {

    /** The switch row of one version: query 4 of the 4 that load a version (no row = off). */
    List<PayStructureStatutoryCategory> findByPayStructureVersionId(UUID payStructureVersionId);

    /**
     * Deletes the switch row of one version at once (Copy, Discard), BEFORE inserting replacements. Flushes pending
     * changes first; does not clear the persistence context (entities of deleted rows go stale).
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from PayStructureStatutoryCategory c where c.payStructureVersionId = :payStructureVersionId")
    int deleteByVersionId(@Param("payStructureVersionId") UUID payStructureVersionId);
}
