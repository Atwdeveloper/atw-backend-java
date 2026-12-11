package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingRepository;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import org.springframework.dao.DataIntegrityViolationException;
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
 * Payroll policy switch per {@link in.anytimework.atwbackend.payroll.domain.PayrollSettingKey},
 * effective-dated - structural twin of {@link PayrollRateService}, just a {@code String settingValue}
 * instead of a {@code BigDecimal rateValue}. No update/edit of an existing row's value and no delete -
 * same append-only reasoning as {@link PayrollRateService}. Authorization
 * ({@code payroll_setting.view/create/toggle_status}) is enforced at the controller.
 *
 * <p>Deliberately does NOT Bean-Validate {@code settingValue} against a fixed set (e.g. "WARN or BLOCK")
 * in Java - that is the {@code chk_payroll_setting_value} DB CHECK constraint's job, keyed per
 * {@code settingKey} (see {@link PayrollSetting}'s Javadoc for why), surfaced to the caller as a clean 409
 * via {@code GlobalExceptionHandler}'s existing {@link DataIntegrityViolationException} handler. Hardcoding
 * the allowed values here too would defeat the entire point of that design: a future key's own allowed
 * values would then require a Java change here, not just a migration.</p>
 */
@Service
public class PayrollSettingService {

    private static final Set<String> ALLOWED_SORT = Set.of("settingKey", "effectiveFrom", "settingValue", "status", "createdAt");
    private static final Set<String> ALLOWED_SORT_CURRENT = Set.of("settingKey", "effectiveFrom", "settingValue", "createdAt");

    private final PayrollSettingRepository settings;
    private final Clock clock;

    PayrollSettingService(PayrollSettingRepository settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<PayrollSettingView> list(PayrollSettingSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<PayrollSetting>> predicates = new ArrayList<>();
        if (criteria.settingKeys() != null && !criteria.settingKeys().isEmpty()) {
            predicates.add(PayrollSettingSpecifications.hasSettingKey(criteria.settingKeys()));
        }
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(PayrollSettingSpecifications.hasStatuses(criteria.statuses()));
        }
        Page<PayrollSetting> page = settings.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PayrollSettingService::toView));
    }

    @Transactional(readOnly = true)
    public PageResponse<PayrollSettingView> listCurrent(PayrollSettingSearchCriteria criteria, LocalDate asOf, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT_CURRENT);
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        List<UUID> currentIds = settings.findCurrentSettingIds(effectiveAsOf);
        if (currentIds.isEmpty()) {
            return PageResponse.from(Page.empty(pageable));
        }
        List<Specification<PayrollSetting>> predicates = new ArrayList<>();
        predicates.add(PayrollSettingSpecifications.hasIds(Set.copyOf(currentIds)));
        if (criteria.settingKeys() != null && !criteria.settingKeys().isEmpty()) {
            predicates.add(PayrollSettingSpecifications.hasSettingKey(criteria.settingKeys()));
        }
        Page<PayrollSetting> page = settings.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PayrollSettingService::toView));
    }

    @Transactional(readOnly = true)
    public PayrollSettingView get(UUID id) {
        return toView(findOrThrow(id));
    }

    @Transactional
    public PayrollSettingView create(CreatePayrollSettingCommand command) {
        if (settings.existsBySettingKeyAndEffectiveFromAndStatus(command.settingKey(), command.effectiveFrom(), ActiveStatus.ACTIVE)) {
            throw new ConflictException("An active setting for " + command.settingKey() + " already exists effective from "
                    + command.effectiveFrom() + ". Deactivate it first if this is a correction, then create the new version.");
        }
        PayrollSetting setting = new PayrollSetting(command.settingKey(), command.settingValue(), command.effectiveFrom());
        setting = settings.save(setting);
        return toView(setting);
    }

    @Transactional
    public PayrollSettingView updateStatus(UUID id, ActiveStatus status) {
        PayrollSetting setting = findOrThrow(id);
        applyStatus(setting, status);
        setting = settings.save(setting);
        return toView(setting);
    }

    @Transactional
    public BulkActionResult bulkUpdateStatus(Set<UUID> ids, ActiveStatus status) {
        List<BulkActionFailure> failures = new ArrayList<>();
        int successCount = 0;
        for (UUID id : ids) {
            try {
                PayrollSetting setting = findOrThrow(id);
                applyStatus(setting, status);
                settings.save(setting);
                successCount++;
            } catch (ResourceNotFoundException e) {
                failures.add(new BulkActionFailure(id, "Not found"));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    private void applyStatus(PayrollSetting setting, ActiveStatus status) {
        if (status == ActiveStatus.ACTIVE) {
            setting.activate();
        } else {
            setting.deactivate();
        }
    }

    private PayrollSetting findOrThrow(UUID id) {
        return settings.findById(id).orElseThrow(() -> new ResourceNotFoundException("Payroll setting not found"));
    }

    private static PayrollSettingView toView(PayrollSetting setting) {
        return new PayrollSettingView(setting.getId(), setting.getSettingKey(), setting.getSettingValue(), setting.getEffectiveFrom(), setting.getStatus());
    }
}
