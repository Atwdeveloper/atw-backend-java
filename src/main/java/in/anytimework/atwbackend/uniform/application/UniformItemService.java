package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.uniform.api.admin.dto.CreateUniformItemRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformItemResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UpdateUniformItemRequest;
import in.anytimework.atwbackend.uniform.domain.DressType;
import in.anytimework.atwbackend.uniform.domain.DressTypeRepository;
import in.anytimework.atwbackend.uniform.domain.UniformItem;
import in.anytimework.atwbackend.uniform.domain.UniformItemRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CRUD for the uniform price catalog (requirement #10). {@code dressTypeName} is batch-resolved for a
 * whole page at once ({@link #list}) - ONE extra query, cheap enough to keep in the single shared
 * response DTO rather than needing a Summary/full split, per this codebase's own list-vs-view DTO
 * standard. Authorization ({@code uniform_catalog.view/create/edit/toggle_status/delete}) is enforced at
 * the controller, shared with {@link DressTypeService} under one permission namespace.
 */
@Service
public class UniformItemService {

    private static final Set<String> ALLOWED_SORT = Set.of("name", "price", "status", "createdAt");

    private final UniformItemRepository uniformItems;
    private final DressTypeRepository dressTypes;
    private final TransactionTemplate requiresNewTransaction;

    UniformItemService(UniformItemRepository uniformItems, DressTypeRepository dressTypes, PlatformTransactionManager transactionManager) {
        this.uniformItems = uniformItems;
        this.dressTypes = dressTypes;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(readOnly = true)
    public PageResponse<UniformItemResponse> list(UniformItemSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<UniformItem>> predicates = new ArrayList<>();
        if (criteria.dressTypeIds() != null && !criteria.dressTypeIds().isEmpty()) {
            predicates.add(UniformItemSpecifications.hasDressTypeId(criteria.dressTypeIds()));
        }
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(UniformItemSpecifications.hasStatuses(criteria.statuses()));
        }
        if (StringUtils.hasText(criteria.search())) {
            predicates.add(UniformItemSpecifications.nameContains(criteria.search()));
        }
        Page<UniformItem> page = uniformItems.findAll(Specifications.allOf(predicates), pageable);
        // Batched, not resolveDressTypeName(UUID) per row - one query for the whole page's dress types.
        Set<UUID> dressTypeIds = page.getContent().stream().map(UniformItem::getDressTypeId).collect(Collectors.toSet());
        Map<UUID, String> dressTypeNamesById = dressTypeIds.isEmpty() ? Map.of()
                : dressTypes.findAllById(dressTypeIds).stream().collect(Collectors.toMap(DressType::getId, DressType::getName));
        return PageResponse.from(page.map(item -> toResponse(item, dressTypeNamesById.get(item.getDressTypeId()))));
    }

    @Transactional(readOnly = true)
    public UniformItemResponse get(UUID id) {
        UniformItem item = findOrThrow(id);
        return toResponse(item, resolveDressTypeName(item.getDressTypeId()));
    }

    @Transactional
    public UniformItemResponse create(CreateUniformItemRequest request) {
        DressType dressType = findDressTypeOrThrow(request.dressTypeId());
        if (uniformItems.existsByDressTypeIdAndName(request.dressTypeId(), request.name())) {
            throw new ConflictException("A catalog item named '" + request.name() + "' already exists under this dress type.");
        }
        UniformItem item = new UniformItem(request.name(), request.dressTypeId(), request.price());
        return toResponse(uniformItems.save(item), dressType.getName());
    }

    @Transactional
    public UniformItemResponse update(UUID id, UpdateUniformItemRequest request) {
        UniformItem item = findOrThrow(id);
        DressType dressType = findDressTypeOrThrow(request.dressTypeId());
        if (uniformItems.existsByDressTypeIdAndNameAndIdNot(request.dressTypeId(), request.name(), id)) {
            throw new ConflictException("A catalog item named '" + request.name() + "' already exists under this dress type.");
        }
        item.update(request.name(), request.dressTypeId(), request.price());
        return toResponse(uniformItems.save(item), dressType.getName());
    }

    @Transactional
    public UniformItemResponse updateStatus(UUID id, ActiveStatus status) {
        UniformItem item = findOrThrow(id);
        applyStatus(item, status);
        return toResponse(uniformItems.save(item), resolveDressTypeName(item.getDressTypeId()));
    }

    @Transactional
    public BulkActionResult bulkUpdateStatus(Set<UUID> ids, ActiveStatus status) {
        List<BulkActionFailure> failures = new ArrayList<>();
        int successCount = 0;
        for (UUID id : ids) {
            try {
                UniformItem item = findOrThrow(id);
                applyStatus(item, status);
                uniformItems.save(item);
                successCount++;
            } catch (ResourceNotFoundException e) {
                failures.add(new BulkActionFailure(id, "Not found"));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    @Transactional
    public void delete(UUID id) {
        UniformItem item = findOrThrow(id);
        try {
            uniformItems.delete(item);
            uniformItems.flush();
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Cannot delete this catalog item because it is referenced by existing orders. Deactivate it instead.");
        }
    }

    public BulkActionResult bulkDelete(Set<UUID> ids) {
        List<BulkActionFailure> failures = new ArrayList<>();
        int successCount = 0;
        for (UUID id : ids) {
            try {
                requiresNewTransaction.executeWithoutResult(status -> delete(id));
                successCount++;
            } catch (ResourceNotFoundException e) {
                failures.add(new BulkActionFailure(id, "Not found"));
            } catch (ConflictException e) {
                failures.add(new BulkActionFailure(id, e.getMessage()));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    private void applyStatus(UniformItem item, ActiveStatus status) {
        if (status == ActiveStatus.ACTIVE) {
            item.activate();
        } else {
            item.deactivate();
        }
    }

    private UniformItem findOrThrow(UUID id) {
        return uniformItems.findById(id).orElseThrow(() -> new ResourceNotFoundException("Uniform catalog item not found"));
    }

    private DressType findDressTypeOrThrow(UUID dressTypeId) {
        return dressTypes.findById(dressTypeId).orElseThrow(() -> new ResourceNotFoundException("Dress type not found"));
    }

    private String resolveDressTypeName(UUID dressTypeId) {
        return dressTypes.findById(dressTypeId).map(DressType::getName).orElse(null);
    }

    private static UniformItemResponse toResponse(UniformItem item, String dressTypeName) {
        return new UniformItemResponse(item.getId(), item.getName(), item.getDressTypeId(), dressTypeName,
                item.getPrice(), item.getStatus());
    }
}
