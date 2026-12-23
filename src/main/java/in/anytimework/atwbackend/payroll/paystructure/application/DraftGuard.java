package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.springframework.data.domain.AuditorAware;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The first persistence step of EVERY draft write (design §5, D16): it makes writes on one Pay Structure take turns
 * and refuses a page that is out of date.
 *
 * <ol>
 *   <li>Lock the structure row ({@code SELECT … FOR UPDATE}). Two Super Admins changing the same structure now run one
 *       after the other, even when no draft exists yet (start and copy).</li>
 *   <li>Compare and bump the structure's revision. The page sends the revision it was built from; if someone changed
 *       the draft since, nothing matches and the answer is 409. The bump also stamps "last changed at / by".</li>
 *   <li>Only then load the draft. The bump empties the persistence context, so anything loaded before it is detached;
 *       the {@link PayStructure} row in particular must never be saved through JPA afterwards (its stale
 *       {@code @Version} would throw).</li>
 * </ol>
 *
 * <p>{@code Propagation.MANDATORY}: the lock and the bump only mean something inside the caller's transaction, so
 * calling this without one fails at once instead of locking nothing.</p>
 */
@Component
public class DraftGuard {

    public static final String STRUCTURE_NOT_FOUND = "Pay Structure not found.";
    public static final String REVISION_CONFLICT = "Someone else changed this draft just now. Reload it and try again.";
    public static final String NO_DRAFT = "This Pay Structure has no draft. Start one first.";
    public static final String DRAFT_EXISTS = "This Pay Structure already has a draft. Open it, or discard it first.";

    private static final String SYSTEM_AUDITOR = "system";

    private final PayStructureRepository structures;
    private final PayStructureVersionRepository versions;
    private final AuditorAware<String> auditorAware;
    private final Clock clock;

    public DraftGuard(PayStructureRepository structures, PayStructureVersionRepository versions,
                      AuditorAware<String> auditorAware, Clock clock) {
        this.structures = structures;
        this.versions = versions;
        this.auditorAware = auditorAware;
        this.clock = clock;
    }

    /**
     * Locks the structure, bumps its revision and loads its draft.
     *
     * @throws ResourceNotFoundException {@value #STRUCTURE_NOT_FOUND} for an unknown id
     * @throws ConflictException         {@value #REVISION_CONFLICT} when {@code expectedRevision} is not the current one
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Locked begin(UUID structureId, long expectedRevision) {
        Objects.requireNonNull(structureId, "structureId");
        PayStructure structure = structures.findByIdForUpdate(structureId)
                .orElseThrow(() -> new ResourceNotFoundException(STRUCTURE_NOT_FOUND));
        PayStructureType type = structure.getVacancyType();
        String auditor = auditorAware.getCurrentAuditor().orElse(SYSTEM_AUDITOR);
        int bumped = structures.bumpRevision(structureId, expectedRevision, Instant.now(clock), auditor);
        if (bumped == 0) {
            throw new ConflictException(REVISION_CONFLICT);
        }
        // The row is locked until commit, so nobody else can have moved the revision past expected + 1.
        PayStructureVersion draft = versions.findDraft(structureId).orElse(null);
        return new Locked(structureId, type, expectedRevision + 1, draft);
    }

    /**
     * A locked structure, after the bump.
     *
     * @param revision the structure's revision now ({@code expectedRevision + 1}); responses return it
     * @param draft    the draft, loaded after the bump (managed), or {@code null} when there is none
     */
    public record Locked(UUID structureId, PayStructureType type, long revision, PayStructureVersion draft) {

        /** The draft, or 404 {@value #NO_DRAFT}. */
        public PayStructureVersion requireDraft() {
            if (draft == null) {
                throw new ResourceNotFoundException(NO_DRAFT);
            }
            return draft;
        }

        /** 409 {@value #DRAFT_EXISTS} when the structure already has a draft. */
        public void requireNoDraft() {
            if (draft != null) {
                throw new ConflictException(DRAFT_EXISTS);
            }
        }

        public boolean hasDraft() {
            return draft != null;
        }
    }
}
