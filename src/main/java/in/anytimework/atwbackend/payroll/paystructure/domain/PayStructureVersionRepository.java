package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayStructureVersionRepository extends JpaRepository<PayStructureVersion, UUID> {

    /** The structure's version in this state; at most one for DRAFT (unique index {@code uq_pay_structure_version_one_draft}). */
    Optional<PayStructureVersion> findByPayStructureIdAndState(UUID payStructureId, PayStructureVersionState state);

    /** The structure's draft, if it has one. */
    default Optional<PayStructureVersion> findDraft(UUID payStructureId) {
        return findByPayStructureIdAndState(payStructureId, PayStructureVersionState.DRAFT);
    }

    /** The structure's versions in this state, oldest number first. */
    List<PayStructureVersion> findByPayStructureIdAndStateOrderByVersionNoAsc(UUID payStructureId,
                                                                               PayStructureVersionState state);

    /** Every ACTIVE version of the structure, ordered by version number (in force and scheduled alike). */
    default List<PayStructureVersion> findActiveVersions(UUID payStructureId) {
        return findByPayStructureIdAndStateOrderByVersionNoAsc(payStructureId, PayStructureVersionState.ACTIVE);
    }

    /** The highest version number of the structure, or 0 when it has none; a new draft gets this + 1 (design D19). */
    @Query("select coalesce(max(v.versionNo), 0) from PayStructureVersion v where v.payStructureId = :payStructureId")
    int maxVersionNo(@Param("payStructureId") UUID payStructureId);

    /** A version only if it belongs to this structure, so a version id from another structure can't be used by mistake. */
    Optional<PayStructureVersion> findByIdAndPayStructureId(UUID id, UUID payStructureId);

    /** The structure's history, newest version first (drafts and ACTIVE versions). */
    List<PayStructureVersion> findByPayStructureIdOrderByVersionNoDesc(UUID payStructureId);

    /** Every version of several structures in one query (the summary list shows four structures; no N+1). */
    List<PayStructureVersion> findByPayStructureIdIn(Collection<UUID> payStructureIds);
}
