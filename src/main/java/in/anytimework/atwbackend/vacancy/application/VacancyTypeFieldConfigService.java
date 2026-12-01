package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldConfig;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldConfigRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Pure frontend-configuration data: for each (vacancyType, fieldKey) pair, whether that field should be
 * shown on the vacancy create/edit form and what default value to pre-fill when hidden - see
 * {@link VacancyTypeFieldConfig}'s class Javadoc for the full contract (always exactly 28 rows, seeded
 * by {@code V45__vacancy.sql}; never enforced as a backend validation rule - a hidden field's submitted
 * value is still accepted by {@code VacancyService}).
 *
 * <p>Deliberately has no {@code create}/{@code delete} - every (vacancyType, fieldKey) pair always
 * exists, so the only operation beyond reading is {@link #upsert}, which is always an in-place update in
 * practice (see that method's Javadoc).</p>
 */
@Service
public class VacancyTypeFieldConfigService {

    private final VacancyTypeFieldConfigRepository configs;

    public VacancyTypeFieldConfigService(VacancyTypeFieldConfigRepository configs) {
        this.configs = configs;
    }

    /**
     * All 28 rows, ordered by {@code vacancyType} then {@code fieldKey} - effectively "grouped by type"
     * already, since every type's 7 rows sort together; not worth the extra complexity of returning a
     * {@code Map<VacancyType, List<VacancyTypeFieldConfigView>>} for a fixed, small 28-row result the
     * frontend can trivially group itself. Unpaginated, same reasoning as every other small, bounded
     * reference listing in this codebase (e.g. {@code DesignationLookupService.list}) - this table can
     * never grow past 28 rows (no create/delete endpoint exists).
     */
    @Transactional(readOnly = true)
    public List<VacancyTypeFieldConfigView> list() {
        return configs.findAllByOrderByVacancyTypeAscFieldKeyAsc().stream()
                .map(VacancyTypeFieldConfigService::toView)
                .toList();
    }

    /**
     * Updates one (vacancyType, fieldKey) row's {@code visible}/{@code defaultValue} in place. Named
     * "upsert" to match this module's own business-rule vocabulary, but every pair is seeded upfront
     * (see {@link VacancyTypeFieldConfig}'s class Javadoc) - this throws {@link ResourceNotFoundException}
     * in the should-never-happen case the pair is missing, rather than silently inserting a 29th row that
     * would break the "always exactly 28 rows" invariant the rest of this module (and the frontend) rely
     * on.
     */
    @Transactional
    public VacancyTypeFieldConfigView upsert(VacancyTypeFieldConfigUpsertCommand command) {
        VacancyTypeFieldConfig config = configs.findByVacancyTypeAndFieldKey(command.vacancyType(), command.fieldKey())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No field-config row exists for " + command.vacancyType() + "/" + command.fieldKey()
                                + " - every (type, key) pair should already be seeded."));
        config.update(command.visible(), command.defaultValue());
        configs.save(config);
        return toView(config);
    }

    private static VacancyTypeFieldConfigView toView(VacancyTypeFieldConfig config) {
        return new VacancyTypeFieldConfigView(config.getId(), config.getVacancyType(), config.getFieldKey(),
                config.isVisible(), config.getDefaultValue());
    }
}
