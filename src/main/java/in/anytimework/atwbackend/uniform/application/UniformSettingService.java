package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.uniform.domain.UniformSetting;
import in.anytimework.atwbackend.uniform.domain.UniformSettingRepository;
import in.anytimework.atwbackend.uniform.domain.UniformSettingType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Admin-adjustable uniform-program threshold CRUD (see {@link UniformSettingType}). No update/edit of an
 * existing setting's value and no delete - append-only history, same reasoning as
 * {@code payroll.application.PayrollRateService} (see that class's own Javadoc). Authorization
 * ({@code uniform_setting.view}) is enforced at the controller for the read endpoints; the create
 * (new-version) and status-toggle endpoints are gated Super-Admin-only instead, with no corresponding
 * permission code at all - see {@code AdminUniformSettingController}.
 */
@Service
public class UniformSettingService {

    private static final Set<String> ALLOWED_SORT = Set.of("settingType", "effectiveFrom", "settingValue", "status", "createdAt");

    private final UniformSettingRepository settings;
    private final Clock clock;

    UniformSettingService(UniformSettingRepository settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<UniformSettingView> list(UniformSettingSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<UniformSetting>> predicates = new ArrayList<>();
        if (criteria.settingTypes() != null && !criteria.settingTypes().isEmpty()) {
            predicates.add(UniformSettingSpecifications.hasSettingType(criteria.settingTypes()));
        }
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(UniformSettingSpecifications.hasStatuses(criteria.statuses()));
        }
        Page<UniformSetting> page = settings.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(UniformSettingService::toView));
    }

    /**
     * Exactly one row per {@link UniformSettingType} - whichever version is currently in force as of
     * {@code asOf} (defaults to today). Only two possible types exist, so this simply resolves each
     * directly rather than needing {@code PayrollRateRepository.findCurrentRateIds}'s DISTINCT-ON
     * native-query optimization (built for 20+ rate types).
     */
    @Transactional(readOnly = true)
    public List<UniformSettingView> listCurrent(LocalDate asOf) {
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        List<UniformSettingView> result = new ArrayList<>();
        for (UniformSettingType type : UniformSettingType.values()) {
            settings.findFirstBySettingTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                            type, ActiveStatus.ACTIVE, effectiveAsOf)
                    .ifPresent(setting -> result.add(toView(setting)));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public UniformSettingView get(UUID id) {
        return toView(findOrThrow(id));
    }

    @Transactional
    public UniformSettingView create(CreateUniformSettingCommand command) {
        if (settings.existsBySettingTypeAndEffectiveFromAndStatus(command.settingType(), command.effectiveFrom(), ActiveStatus.ACTIVE)) {
            throw new ConflictException("An active " + command.settingType() + " setting effective from "
                    + command.effectiveFrom() + " already exists. Deactivate it first if this is a correction.");
        }
        UniformSetting setting = new UniformSetting(command.settingType(), command.settingValue(), command.effectiveFrom());
        return toView(settings.save(setting));
    }

    @Transactional
    public UniformSettingView updateStatus(UUID id, ActiveStatus status) {
        UniformSetting setting = findOrThrow(id);
        if (status == ActiveStatus.ACTIVE) {
            setting.activate();
        } else {
            setting.deactivate();
        }
        return toView(settings.save(setting));
    }

    private UniformSetting findOrThrow(UUID id) {
        return settings.findById(id).orElseThrow(() -> new ResourceNotFoundException("Uniform setting not found"));
    }

    private static UniformSettingView toView(UniformSetting setting) {
        return new UniformSettingView(setting.getId(), setting.getSettingType(), setting.getSettingValue(),
                setting.getEffectiveFrom(), setting.getStatus());
    }
}
