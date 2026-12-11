package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayComponent;
import in.anytimework.atwbackend.payroll.domain.PayComponentRepository;
import in.anytimework.atwbackend.payroll.domain.PayComponentStatutoryMapping;
import in.anytimework.atwbackend.payroll.domain.PayComponentStatutoryMappingRepository;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Covers BOTH halves of this module's third admin concept - the simple, non-effective-dated
 * {@link PayComponent} catalog, and the versioned, effective-dated {@link PayComponentStatutoryMapping}
 * that hangs off it - the same way {@code AdminPayrollRateController} handles its one concept (see this
 * module's other two services, {@link PayrollRateService}/{@link PayrollSettingService}, for the single-
 * concept shape this class doubles up). The two halves share no persistence or transaction state; they are
 * combined here only because the task that created them groups "components+mapping" as one admin surface.
 *
 * <p>Authorization ({@code pay_component.*} / {@code pay_component_statutory_mapping.*} - two independent
 * permission modules, even though one controller/service serves both) is enforced at the controller.</p>
 */
@Service
public class PayComponentService {

    // ---- pay_component: simple catalog, NOT effective-dated --------------------------------------

    private static final Set<String> COMPONENT_ALLOWED_SORT = Set.of("code", "name", "displayOrder", "status", "createdAt");

    private final PayComponentRepository components;

    // ---- pay_component_statutory_mapping: versioned/effective-dated, same shape as PayrollRate ----

    private static final Set<String> MAPPING_ALLOWED_SORT =
            Set.of("payComponentId", "statutoryHead", "effectiveFrom", "excluded", "status", "createdAt");
    private static final Set<String> MAPPING_ALLOWED_SORT_CURRENT =
            Set.of("payComponentId", "statutoryHead", "effectiveFrom", "excluded", "createdAt");

    private final PayComponentStatutoryMappingRepository mappings;
    private final Clock clock;

    PayComponentService(PayComponentRepository components, PayComponentStatutoryMappingRepository mappings, Clock clock) {
        this.components = components;
        this.mappings = mappings;
        this.clock = clock;
    }

    // ================================================================================================
    // pay_component
    // ================================================================================================

    @Transactional(readOnly = true)
    public PageResponse<PayComponentView> listComponents(PayComponentSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, COMPONENT_ALLOWED_SORT);
        List<Specification<PayComponent>> predicates = new ArrayList<>();
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(PayComponentSpecifications.hasStatuses(criteria.statuses()));
        }
        if (StringUtils.hasText(criteria.search())) {
            predicates.add(PayComponentSpecifications.codeOrNameContains(criteria.search()));
        }
        Page<PayComponent> page = components.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PayComponentService::toView));
    }

    @Transactional(readOnly = true)
    public PayComponentView getComponent(UUID id) {
        return toView(findComponentOrThrow(id));
    }

    @Transactional
    public PayComponentView createComponent(CreatePayComponentCommand command) {
        if (components.existsByCode(command.code())) {
            throw new ConflictException("A pay component with code '" + command.code() + "' already exists.");
        }
        PayComponent component = new PayComponent(command.code(), command.name(), command.displayOrder());
        component = components.save(component);
        return toView(component);
    }

    @Transactional
    public PayComponentView updateComponentStatus(UUID id, ActiveStatus status) {
        PayComponent component = findComponentOrThrow(id);
        applyComponentStatus(component, status);
        component = components.save(component);
        return toView(component);
    }

    @Transactional
    public BulkActionResult bulkUpdateComponentStatus(Set<UUID> ids, ActiveStatus status) {
        List<BulkActionFailure> failures = new ArrayList<>();
        int successCount = 0;
        for (UUID id : ids) {
            try {
                PayComponent component = findComponentOrThrow(id);
                applyComponentStatus(component, status);
                components.save(component);
                successCount++;
            } catch (ResourceNotFoundException e) {
                failures.add(new BulkActionFailure(id, "Not found"));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    private void applyComponentStatus(PayComponent component, ActiveStatus status) {
        if (status == ActiveStatus.ACTIVE) {
            component.activate();
        } else {
            component.deactivate();
        }
    }

    private PayComponent findComponentOrThrow(UUID id) {
        return components.findById(id).orElseThrow(() -> new ResourceNotFoundException("Pay component not found"));
    }

    private static PayComponentView toView(PayComponent component) {
        return new PayComponentView(component.getId(), component.getCode(), component.getName(), component.getDisplayOrder(), component.getStatus());
    }

    // ================================================================================================
    // pay_component_statutory_mapping
    // ================================================================================================

    @Transactional(readOnly = true)
    public PageResponse<PayComponentStatutoryMappingView> listMappings(PayComponentStatutoryMappingSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, MAPPING_ALLOWED_SORT);
        Page<PayComponentStatutoryMapping> page = mappings.findAll(Specifications.allOf(mappingPredicates(criteria)), pageable);
        return PageResponse.from(page.map(PayComponentService::toView));
    }

    /** Exactly one row per (component, head) pair - whichever version is currently in force as of {@code asOf} (defaults to today). Mirrors {@code PayrollRateService.listCurrent} exactly. */
    @Transactional(readOnly = true)
    public PageResponse<PayComponentStatutoryMappingView> listCurrentMappings(
            PayComponentStatutoryMappingSearchCriteria criteria, LocalDate asOf, Pageable pageable) {
        SortValidation.assertSortable(pageable, MAPPING_ALLOWED_SORT_CURRENT);
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        List<UUID> currentIds = mappings.findCurrentMappingIds(effectiveAsOf);
        if (currentIds.isEmpty()) {
            return PageResponse.from(Page.empty(pageable));
        }
        List<Specification<PayComponentStatutoryMapping>> predicates = mappingPredicates(criteria);
        predicates.add(PayComponentStatutoryMappingSpecifications.hasIds(Set.copyOf(currentIds)));
        Page<PayComponentStatutoryMapping> page = mappings.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PayComponentService::toView));
    }

    private List<Specification<PayComponentStatutoryMapping>> mappingPredicates(PayComponentStatutoryMappingSearchCriteria criteria) {
        List<Specification<PayComponentStatutoryMapping>> predicates = new ArrayList<>();
        if (criteria.payComponentIds() != null && !criteria.payComponentIds().isEmpty()) {
            predicates.add(PayComponentStatutoryMappingSpecifications.hasPayComponentIds(criteria.payComponentIds()));
        }
        if (criteria.statutoryHeads() != null && !criteria.statutoryHeads().isEmpty()) {
            predicates.add(PayComponentStatutoryMappingSpecifications.hasStatutoryHeads(criteria.statutoryHeads()));
        }
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(PayComponentStatutoryMappingSpecifications.hasStatuses(criteria.statuses()));
        }
        return predicates;
    }

    @Transactional(readOnly = true)
    public PayComponentStatutoryMappingView getMapping(UUID id) {
        return toView(findMappingOrThrow(id));
    }

    @Transactional
    public PayComponentStatutoryMappingView createStatutoryMapping(CreatePayComponentStatutoryMappingCommand command) {
        if (!components.existsById(command.payComponentId())) {
            throw new ResourceNotFoundException("Pay component not found");
        }
        if (mappings.existsByPayComponentIdAndStatutoryHeadAndEffectiveFromAndStatus(
                command.payComponentId(), command.statutoryHead(), command.effectiveFrom(), ActiveStatus.ACTIVE)) {
            throw new ConflictException("An active " + command.statutoryHead() + " mapping for this pay component already "
                    + "exists effective from " + command.effectiveFrom() + ". Deactivate it first if this is a correction, "
                    + "then create the new version.");
        }
        PayComponentStatutoryMapping mapping = new PayComponentStatutoryMapping(
                command.payComponentId(), command.statutoryHead(), command.excluded(), command.effectiveFrom());
        mapping = mappings.save(mapping);
        return toView(mapping);
    }

    @Transactional
    public PayComponentStatutoryMappingView updateMappingStatus(UUID id, ActiveStatus status) {
        PayComponentStatutoryMapping mapping = findMappingOrThrow(id);
        applyMappingStatus(mapping, status);
        mapping = mappings.save(mapping);
        return toView(mapping);
    }

    @Transactional
    public BulkActionResult bulkUpdateMappingStatus(Set<UUID> ids, ActiveStatus status) {
        List<BulkActionFailure> failures = new ArrayList<>();
        int successCount = 0;
        for (UUID id : ids) {
            try {
                PayComponentStatutoryMapping mapping = findMappingOrThrow(id);
                applyMappingStatus(mapping, status);
                mappings.save(mapping);
                successCount++;
            } catch (ResourceNotFoundException e) {
                failures.add(new BulkActionFailure(id, "Not found"));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    private void applyMappingStatus(PayComponentStatutoryMapping mapping, ActiveStatus status) {
        if (status == ActiveStatus.ACTIVE) {
            mapping.activate();
        } else {
            mapping.deactivate();
        }
    }

    private PayComponentStatutoryMapping findMappingOrThrow(UUID id) {
        return mappings.findById(id).orElseThrow(() -> new ResourceNotFoundException("Pay component statutory mapping not found"));
    }

    private static PayComponentStatutoryMappingView toView(PayComponentStatutoryMapping mapping) {
        return new PayComponentStatutoryMappingView(mapping.getId(), mapping.getPayComponentId(), mapping.getStatutoryHead(),
                mapping.isExcluded(), mapping.getEffectiveFrom(), mapping.getStatus());
    }
}
