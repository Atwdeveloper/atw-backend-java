package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.uniform.api.admin.dto.CreateDressTypeRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.DressTypeResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UpdateDressTypeRequest;
import in.anytimework.atwbackend.uniform.domain.DressType;
import in.anytimework.atwbackend.uniform.domain.DressTypeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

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
 * Pure unit tests (no Spring context, no DB) for {@link DressTypeService}. Kept deliberately light -
 * this service mirrors {@code masterdata.application.SkillCategoryService}'s already-proven CRUD shape
 * feature-for-feature, so coverage here focuses on the parts specific to this service rather than
 * re-proving a pattern already established elsewhere in this codebase.
 */
class DressTypeServiceTest {

    private final DressTypeRepository dressTypes = mock(DressTypeRepository.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private DressTypeService service() {
        return new DressTypeService(dressTypes, transactionManager);
    }

    @Test
    void create_withDuplicateName_throwsConflict() {
        when(dressTypes.existsByName("Shirt")).thenReturn(true);

        assertThatThrownBy(() -> service().create(new CreateDressTypeRequest("Shirt")))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Shirt");
        verify(dressTypes, never()).save(any());
    }

    @Test
    void create_happyPath_startsActive() {
        when(dressTypes.existsByName("Shirt")).thenReturn(false);
        when(dressTypes.save(any())).thenAnswer(inv -> inv.getArgument(0));

        DressTypeResponse response = service().create(new CreateDressTypeRequest("Shirt"));

        assertThat(response.name()).isEqualTo("Shirt");
        assertThat(response.status()).isEqualTo(ActiveStatus.ACTIVE);
    }

    @Test
    void update_withNameClashingAnotherDressType_throwsConflict() {
        UUID id = UUID.randomUUID();
        when(dressTypes.findById(id)).thenReturn(Optional.of(new DressType("Shirt")));
        when(dressTypes.existsByNameAndIdNot("Trousers", id)).thenReturn(true);

        assertThatThrownBy(() -> service().update(id, new UpdateDressTypeRequest("Trousers")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void update_renamesSuccessfully() {
        UUID id = UUID.randomUUID();
        when(dressTypes.findById(id)).thenReturn(Optional.of(new DressType("Shirt")));
        when(dressTypes.existsByNameAndIdNot("Half Sleeve Shirt", id)).thenReturn(false);
        when(dressTypes.save(any())).thenAnswer(inv -> inv.getArgument(0));

        DressTypeResponse response = service().update(id, new UpdateDressTypeRequest("Half Sleeve Shirt"));

        assertThat(response.name()).isEqualTo("Half Sleeve Shirt");
    }

    @Test
    void get_withUnknownId_throwsResourceNotFound() {
        UUID id = UUID.randomUUID();
        when(dressTypes.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().get(id)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateStatus_toInactive_deactivates() {
        UUID id = UUID.randomUUID();
        when(dressTypes.findById(id)).thenReturn(Optional.of(new DressType("Shirt")));
        when(dressTypes.save(any())).thenAnswer(inv -> inv.getArgument(0));

        DressTypeResponse response = service().updateStatus(id, ActiveStatus.INACTIVE);

        assertThat(response.status()).isEqualTo(ActiveStatus.INACTIVE);
    }

    @Test
    void delete_whenReferencedByCatalogItems_throwsConflictNotDataIntegrityViolation() {
        UUID id = UUID.randomUUID();
        when(dressTypes.findById(id)).thenReturn(Optional.of(new DressType("Shirt")));
        doThrow(new DataIntegrityViolationException("fk violation")).when(dressTypes).flush();

        assertThatThrownBy(() -> service().delete(id))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("catalog items");
    }

    @Test
    void delete_unknownId_throwsResourceNotFound() {
        UUID id = UUID.randomUUID();
        when(dressTypes.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().delete(id)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void bulkDelete_partialSuccess_reportsFailureForUnknownId() {
        UUID knownId = UUID.randomUUID();
        UUID unknownId = UUID.randomUUID();
        when(dressTypes.findById(knownId)).thenReturn(Optional.of(new DressType("Shirt")));
        when(dressTypes.findById(unknownId)).thenReturn(Optional.empty());

        BulkActionResult result = service().bulkDelete(Set.of(knownId, unknownId));

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).hasSize(1);
        assertThat(result.failures().get(0).id()).isEqualTo(unknownId);
    }
}
