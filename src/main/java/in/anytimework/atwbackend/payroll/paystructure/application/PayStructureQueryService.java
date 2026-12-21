package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Payroll Setup → Pay Structures, the reads (design §8.1 #1-#4): the list, the form rules, a structure's history and
 * one version in full.
 *
 * <p><b>Flow:</b> {@code AdminPayStructureController} → this service → the paystructure repositories (through
 * {@link PayStructureLoader}) and {@code StatutoryService} → PostgreSQL; {@link PayStructureViewAssembler} turns the
 * loaded data into views. Read-only transactions, no locks: the {@code revision} returned is what the next draft write
 * must send back.</p>
 */
@Service
@Transactional(readOnly = true)
public class PayStructureQueryService {

    public static final String VERSION_NOT_FOUND = "Pay Structure version not found.";

    private final PayStructureRepository structures;
    private final PayStructureVersionRepository versions;
    private final PayStructureViewAssembler views;

    public PayStructureQueryService(PayStructureRepository structures, PayStructureVersionRepository versions,
                                    PayStructureViewAssembler views) {
        this.structures = structures;
        this.versions = versions;
        this.views = views;
    }

    /** #1: the four global structures in type order (Salary, Daily, Hourly, Piece Rate). */
    public List<PayStructureSummaryView> list() {
        return views.summaries(structures.findGlobalInTypeOrder());
    }

    /** One structure's list row. */
    public PayStructureSummaryView summary(UUID structureId) {
        return views.summaries(List.of(require(structureId))).get(0);
    }

    /** #2: everything the dialog and Try it need for one vacancy type (design D26). */
    public PayStructureFormRulesView formRules(PayStructureType vacancyType) {
        Objects.requireNonNull(vacancyType, "vacancyType");
        PayStructure structure = structures.findByVacancyTypeAndCompanyIdIsNullAndVacancyIdIsNull(vacancyType)
                .orElseThrow(() -> new ResourceNotFoundException(DraftGuard.STRUCTURE_NOT_FOUND));
        return views.formRules(structure);
    }

    /** #3: the structure's versions, newest first. */
    public List<PayStructureVersionSummaryView> versions(UUID structureId) {
        require(structureId);
        return views.versionSummaries(structureId);
    }

    /** #4: one version in full (design §8.3); a version of another structure is "not found". */
    public PayStructureVersionView version(UUID structureId, UUID versionId) {
        PayStructure structure = require(structureId);
        PayStructureVersion version = versions.findByIdAndPayStructureId(versionId, structureId)
                .orElseThrow(() -> new ResourceNotFoundException(VERSION_NOT_FOUND));
        return views.versionView(structure.getId(), structure.getVacancyType(), structure.revision(), version);
    }

    private PayStructure require(UUID structureId) {
        return structures.findById(structureId)
                .orElseThrow(() -> new ResourceNotFoundException(DraftGuard.STRUCTURE_NOT_FOUND));
    }
}
