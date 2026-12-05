package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.uniform.api.admin.dto.CreateDressTypeRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.DressTypeResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UpdateDressTypeRequest;
import in.anytimework.atwbackend.uniform.domain.DressType;
import in.anytimework.atwbackend.uniform.domain.DressTypeRepository;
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
import java.util.Set;
import java.util.UUID;

/**
 * CRUD for dress types (Shirt, Trousers, Cap, ...) - a small, admin-curated catalog grouping for
 * {@code UniformItem}. Authorization ({@code uniform_catalog.view/create/edit/toggle_status/delete}) is
 * enforced at the controller - shared with {@code UniformItemService} under one permission namespace, a
 * deliberate simplification since the same admin staff manage both together (see the implementation
 * plan). Mirrors {@code masterdata.application.SkillCategoryService} feature-for-feature, minus the
 * generated {@code code} field (see {@code DressType}'s own Javadoc for why).
 */
@Service
public class DressTypeService {

    /** Real, directly queryable scalar columns only - see {@link SortValidation}'s Javadoc for why. */
    private static final Set<String> ALLOWED_SORT = Set.of("name", "status", "createdAt");

    private final DressTypeRepository dressTypes;
    private final TransactionTemplate requiresNewTransaction;

    DressTypeService(DressTypeRepository dressTypes, PlatformTransactionManager transactionManager) {
        this.dressTypes = dressTypes;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(readOnly = true)
    public PageResponse<DressTypeResponse> list(DressTypeSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<DressType>> predicates = new ArrayList<>();
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(DressTypeSpecifications.hasStatuses(criteria.statuses()));
        }
        if (StringUtils.hasText(criteria.search())) {
            predicates.add(DressTypeSpecifications.nameContains(criteria.search()));
        }
        Page<DressType> page = dressTypes.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(DressTypeService::toResponse));
    }

    @Transactional(readOnly = true)
    public DressTypeResponse get(UUID id) {
        return toResponse(findOrThrow(id));
    }

    @Transactional
    public DressTypeResponse create(CreateDressTypeRequest request) {
        if (dressTypes.existsByName(request.name())) {
            throw new ConflictException("A dress type named '" + request.name() + "' already exists.");
        }
        return toResponse(dressTypes.save(new DressType(request.name())));
    }

    @Transactional
    public DressTypeResponse update(UUID id, UpdateDressTypeRequest request) {
        DressType dressType = findOrThrow(id);
        if (dressTypes.existsByNameAndIdNot(request.name(), id)) {
            throw new ConflictException("A dress type named '" + request.name() + "' already exists.");
        }
        dressType.rename(request.name());
        return toResponse(dressTypes.save(dressType));
    }

    @Transactional
    public DressTypeResponse updateStatus(UUID id, ActiveStatus status) {
        DressType dressType = findOrThrow(id);
        applyStatus(dressType, status);
        return toResponse(dressTypes.save(dressType));
    }

    @Transactional
    public BulkActionResult bulkUpdateStatus(Set<UUID> ids, ActiveStatus status) {
        List<BulkActionFailure> failures = new ArrayList<>();
        int successCount = 0;
        for (UUID id : ids) {
            try {
                DressType dressType = findOrThrow(id);
                applyStatus(dressType, status);
                dressTypes.save(dressType);
                successCount++;
            } catch (ResourceNotFoundException e) {
                failures.add(new BulkActionFailure(id, "Not found"));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    @Transactional
    public void delete(UUID id) {
        DressType dressType = findOrThrow(id);
        try {
            dressTypes.delete(dressType);
            dressTypes.flush();
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException(
                    "Cannot delete this dress type because it still has catalog items. Deactivate it instead.");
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

    private void applyStatus(DressType dressType, ActiveStatus status) {
        if (status == ActiveStatus.ACTIVE) {
            dressType.activate();
        } else {
            dressType.deactivate();
        }
    }

    private DressType findOrThrow(UUID id) {
        return dressTypes.findById(id).orElseThrow(() -> new ResourceNotFoundException("Dress type not found"));
    }

    private static DressTypeResponse toResponse(DressType dressType) {
        return new DressTypeResponse(dressType.getId(), dressType.getName(), dressType.getStatus());
    }
}
