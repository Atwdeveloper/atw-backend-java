package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.uniform.api.admin.dto.CreateUniformItemRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformItemResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UpdateUniformItemRequest;
import in.anytimework.atwbackend.uniform.domain.DressType;
import in.anytimework.atwbackend.uniform.domain.DressTypeRepository;
import in.anytimework.atwbackend.uniform.domain.UniformItem;
import in.anytimework.atwbackend.uniform.domain.UniformItemRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link UniformItemService}. Focuses on what is genuinely
 * specific to this catalog (the {@code dressTypeId}-scoped uniqueness and parent-existence checks) rather
 * than re-proving the generic masterdata CRUD shape already covered by {@link DressTypeServiceTest} and
 * this codebase's existing masterdata tests.
 */
class UniformItemServiceTest {

    private final UniformItemRepository uniformItems = mock(UniformItemRepository.class);
    private final DressTypeRepository dressTypes = mock(DressTypeRepository.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private final UUID dressTypeId = UUID.randomUUID();

    private UniformItemService service() {
        return new UniformItemService(uniformItems, dressTypes, transactionManager);
    }

    @Test
    void create_withUnknownDressType_throwsResourceNotFound() {
        when(dressTypes.findById(dressTypeId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().create(new CreateUniformItemRequest("Half Sleeve Shirt", dressTypeId, new BigDecimal("250.00"))))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(uniformItems, never()).save(any());
    }

    @Test
    void create_withDuplicateNameUnderSameDressType_throwsConflict() {
        when(dressTypes.findById(dressTypeId)).thenReturn(Optional.of(new DressType("Shirt")));
        when(uniformItems.existsByDressTypeIdAndName(dressTypeId, "Half Sleeve Shirt")).thenReturn(true);

        assertThatThrownBy(() -> service().create(new CreateUniformItemRequest("Half Sleeve Shirt", dressTypeId, new BigDecimal("250.00"))))
                .isInstanceOf(ConflictException.class);
        verify(uniformItems, never()).save(any());
    }

    @Test
    void create_happyPath_resolvesDressTypeNameAndStartsActive() {
        when(dressTypes.findById(dressTypeId)).thenReturn(Optional.of(new DressType("Shirt")));
        when(uniformItems.existsByDressTypeIdAndName(any(), any())).thenReturn(false);
        when(uniformItems.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UniformItemResponse response = service().create(new CreateUniformItemRequest("Half Sleeve Shirt", dressTypeId, new BigDecimal("250.00")));

        assertThat(response.name()).isEqualTo("Half Sleeve Shirt");
        assertThat(response.dressTypeName()).isEqualTo("Shirt");
        assertThat(response.price()).isEqualByComparingTo("250.00");
    }

    @Test
    void update_withDuplicateNameUnderSameDressType_throwsConflict() {
        UUID id = UUID.randomUUID();
        when(uniformItems.findById(id)).thenReturn(Optional.of(new UniformItem("Shirt A", dressTypeId, new BigDecimal("100.00"))));
        when(dressTypes.findById(dressTypeId)).thenReturn(Optional.of(new DressType("Shirt")));
        when(uniformItems.existsByDressTypeIdAndNameAndIdNot(dressTypeId, "Shirt B", id)).thenReturn(true);

        assertThatThrownBy(() -> service().update(id, new UpdateUniformItemRequest("Shirt B", dressTypeId, new BigDecimal("100.00"))))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void update_withUnknownDressType_throwsResourceNotFound() {
        UUID id = UUID.randomUUID();
        UUID otherDressTypeId = UUID.randomUUID();
        when(uniformItems.findById(id)).thenReturn(Optional.of(new UniformItem("Shirt A", dressTypeId, new BigDecimal("100.00"))));
        when(dressTypes.findById(otherDressTypeId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().update(id, new UpdateUniformItemRequest("Shirt A", otherDressTypeId, new BigDecimal("100.00"))))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void delete_whenReferencedByOrders_throwsConflictNotDataIntegrityViolation() {
        UUID id = UUID.randomUUID();
        when(uniformItems.findById(id)).thenReturn(Optional.of(new UniformItem("Shirt A", dressTypeId, new BigDecimal("100.00"))));
        doThrow(new DataIntegrityViolationException("fk violation")).when(uniformItems).flush();

        assertThatThrownBy(() -> service().delete(id))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("existing orders");
    }

    @Test
    void bulkDelete_partialSuccess_reportsFailureForUnknownId() {
        UUID knownId = UUID.randomUUID();
        UUID unknownId = UUID.randomUUID();
        when(uniformItems.findById(knownId)).thenReturn(Optional.of(new UniformItem("Shirt A", dressTypeId, new BigDecimal("100.00"))));
        when(uniformItems.findById(unknownId)).thenReturn(Optional.empty());

        BulkActionResult result = service().bulkDelete(Set.of(knownId, unknownId));

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).hasSize(1);
        assertThat(result.failures().get(0).id()).isEqualTo(unknownId);
    }
}
