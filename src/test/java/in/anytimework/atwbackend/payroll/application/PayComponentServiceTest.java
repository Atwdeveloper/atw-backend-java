package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayComponent;
import in.anytimework.atwbackend.payroll.domain.PayComponentRepository;
import in.anytimework.atwbackend.payroll.domain.PayComponentStatutoryMapping;
import in.anytimework.atwbackend.payroll.domain.PayComponentStatutoryMappingRepository;
import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link PayComponentService} - covers both halves it
 * owns: the simple {@code pay_component} catalog (create/duplicate-code conflict/status toggle) and the
 * versioned {@code pay_component_statutory_mapping} (create/unknown-component/duplicate-version conflict/
 * status toggle/bulk status), mirroring {@link PayrollRateServiceTest}'s shape for each half.
 */
class PayComponentServiceTest {

    private final PayComponentRepository components = mock(PayComponentRepository.class);
    private final PayComponentStatutoryMappingRepository mappings = mock(PayComponentStatutoryMappingRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private PayComponentService service() {
        return new PayComponentService(components, mappings, clock);
    }

    // ================================================================================================
    // pay_component
    // ================================================================================================

    @Test
    void createComponent_success_savesAnActiveRowAndReturnsIt() {
        when(components.existsByCode("BONUS")).thenReturn(false);
        when(components.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PayComponentView view = service().createComponent(new CreatePayComponentCommand("BONUS", "Bonus", 1));

        assertThat(view.code()).isEqualTo("BONUS");
        assertThat(view.name()).isEqualTo("Bonus");
        assertThat(view.displayOrder()).isEqualTo(1);
        assertThat(view.status()).isEqualTo(ActiveStatus.ACTIVE);
        verify(components).save(any());
    }

    @Test
    void createComponent_rejectsADuplicateCode() {
        when(components.existsByCode("BONUS")).thenReturn(true);

        assertThatThrownBy(() -> service().createComponent(new CreatePayComponentCommand("BONUS", "Bonus (again)", 2)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already exists");

        verify(components, never()).save(any());
    }

    @Test
    void updateComponentStatus_unknownId_throwsResourceNotFound() {
        when(components.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().updateComponentStatus(UUID.randomUUID(), ActiveStatus.INACTIVE))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void bulkUpdateComponentStatus_unknownIdInsideABatch_becomesAFailure_otherIdsStillSucceed() {
        UUID succeedsId = UUID.randomUUID();
        UUID unknownId = UUID.randomUUID();
        PayComponent succeeds = new PayComponent("EL", "EL Allowance", 2);
        when(components.findById(succeedsId)).thenReturn(Optional.of(succeeds));
        when(components.findById(unknownId)).thenReturn(Optional.empty());
        when(components.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BulkActionResult result = service().bulkUpdateComponentStatus(Set.of(succeedsId, unknownId), ActiveStatus.INACTIVE);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).hasSize(1);
        assertThat(succeeds.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
    }

    // ================================================================================================
    // pay_component_statutory_mapping
    // ================================================================================================

    @Test
    void createStatutoryMapping_success_savesAnActiveRowAndReturnsIt() {
        UUID componentId = UUID.randomUUID();
        LocalDate effectiveFrom = LocalDate.of(2026, 12, 1);
        when(components.existsById(componentId)).thenReturn(true);
        when(mappings.existsByPayComponentIdAndStatutoryHeadAndEffectiveFromAndStatus(
                componentId, StatutoryHead.WAGE_BASE_TEST, effectiveFrom, ActiveStatus.ACTIVE)).thenReturn(false);
        when(mappings.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PayComponentStatutoryMappingView view = service().createStatutoryMapping(
                new CreatePayComponentStatutoryMappingCommand(componentId, StatutoryHead.WAGE_BASE_TEST, true, effectiveFrom));

        assertThat(view.payComponentId()).isEqualTo(componentId);
        assertThat(view.statutoryHead()).isEqualTo(StatutoryHead.WAGE_BASE_TEST);
        assertThat(view.excluded()).isTrue();
        assertThat(view.status()).isEqualTo(ActiveStatus.ACTIVE);
    }

    @Test
    void createStatutoryMapping_unknownPayComponentId_throwsResourceNotFound() {
        UUID componentId = UUID.randomUUID();
        when(components.existsById(componentId)).thenReturn(false);

        assertThatThrownBy(() -> service().createStatutoryMapping(
                new CreatePayComponentStatutoryMappingCommand(componentId, StatutoryHead.WAGE_BASE_TEST, true, LocalDate.of(2026, 12, 1))))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(mappings, never()).save(any());
    }

    @Test
    void createStatutoryMapping_rejectsADuplicateActiveVersionForTheSamePairAndEffectiveDate() {
        UUID componentId = UUID.randomUUID();
        LocalDate effectiveFrom = LocalDate.of(2026, 12, 1);
        when(components.existsById(componentId)).thenReturn(true);
        when(mappings.existsByPayComponentIdAndStatutoryHeadAndEffectiveFromAndStatus(
                componentId, StatutoryHead.WAGE_BASE_TEST, effectiveFrom, ActiveStatus.ACTIVE)).thenReturn(true);

        assertThatThrownBy(() -> service().createStatutoryMapping(
                new CreatePayComponentStatutoryMappingCommand(componentId, StatutoryHead.WAGE_BASE_TEST, false, effectiveFrom)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already exists");

        verify(mappings, never()).save(any());
    }

    @Test
    void updateMappingStatus_unknownId_throwsResourceNotFound() {
        when(mappings.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().updateMappingStatus(UUID.randomUUID(), ActiveStatus.INACTIVE))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void bulkUpdateMappingStatus_allSucceed_reportsFullSuccessAndNoFailures() {
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        PayComponentStatutoryMapping first = new PayComponentStatutoryMapping(
                UUID.randomUUID(), StatutoryHead.WAGE_BASE_TEST, true, LocalDate.of(2026, 1, 1));
        PayComponentStatutoryMapping second = new PayComponentStatutoryMapping(
                UUID.randomUUID(), StatutoryHead.WAGE_BASE_TEST, false, LocalDate.of(2026, 1, 1));
        when(mappings.findById(firstId)).thenReturn(Optional.of(first));
        when(mappings.findById(secondId)).thenReturn(Optional.of(second));
        when(mappings.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BulkActionResult result = service().bulkUpdateMappingStatus(Set.of(firstId, secondId), ActiveStatus.INACTIVE);

        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.failures()).isEmpty();
        assertThat(first.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(second.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
    }
}
