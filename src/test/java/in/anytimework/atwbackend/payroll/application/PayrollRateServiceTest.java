package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollRate;
import in.anytimework.atwbackend.payroll.domain.PayrollRateRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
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
 * Pure unit tests (no Spring context, no DB) for {@link PayrollRateService} - mirrors
 * {@code MinimumWageRateServiceTest}'s style exactly: {@link PayrollRateService#create}'s one real business
 * rule (the duplicate-active-version conflict), the activate/deactivate status toggle, and
 * {@link PayrollRateService#bulkUpdateStatus}'s partial-success semantics.
 */
class PayrollRateServiceTest {

    private final PayrollRateRepository rates = mock(PayrollRateRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private PayrollRateService service() {
        return new PayrollRateService(rates, clock);
    }

    // ---- create(): success and the duplicate-active-version conflict --------------------------

    @Test
    void create_success_savesAnActiveRowAndReturnsIt() {
        LocalDate effectiveFrom = LocalDate.of(2026, 12, 1);
        when(rates.existsByRateTypeAndEffectiveFromAndStatus(
                PayrollRateType.GST_PERCENT, effectiveFrom, ActiveStatus.ACTIVE)).thenReturn(false);
        when(rates.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PayrollRateView view = service().create(
                new CreatePayrollRateCommand(PayrollRateType.GST_PERCENT, new BigDecimal("18.0000"), effectiveFrom));

        assertThat(view.rateType()).isEqualTo(PayrollRateType.GST_PERCENT);
        assertThat(view.rateValue()).isEqualByComparingTo("18.0000");
        assertThat(view.effectiveFrom()).isEqualTo(effectiveFrom);
        assertThat(view.status()).isEqualTo(ActiveStatus.ACTIVE);
        verify(rates).save(any());
    }

    @Test
    void create_rejectsADuplicateActiveVersionForTheSameRateTypeAndEffectiveDate() {
        LocalDate effectiveFrom = LocalDate.of(2026, 12, 1);
        when(rates.existsByRateTypeAndEffectiveFromAndStatus(
                PayrollRateType.STANDARD_MONTH_DAYS, effectiveFrom, ActiveStatus.ACTIVE)).thenReturn(true);

        assertThatThrownBy(() -> service().create(
                new CreatePayrollRateCommand(PayrollRateType.STANDARD_MONTH_DAYS, new BigDecimal("26.0000"), effectiveFrom)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already exists");

        verify(rates, never()).save(any());
    }

    // ---- updateStatus(): activate/deactivate ---------------------------------------------------

    @Test
    void updateStatus_toInactive_deactivatesAnActiveRate() {
        PayrollRate rate = new PayrollRate(PayrollRateType.GRATUITY_PERCENT, new BigDecimal("4.8100"), LocalDate.of(2026, 1, 1));
        UUID id = UUID.randomUUID();
        when(rates.findById(id)).thenReturn(Optional.of(rate));
        when(rates.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PayrollRateView view = service().updateStatus(id, ActiveStatus.INACTIVE);

        assertThat(view.status()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(rate.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
    }

    @Test
    void updateStatus_toActive_reactivatesADeactivatedRate() {
        PayrollRate rate = new PayrollRate(PayrollRateType.EMPLOYER_ESIC_PERCENT, new BigDecimal("3.2500"), LocalDate.of(2026, 1, 1));
        rate.deactivate();
        UUID id = UUID.randomUUID();
        when(rates.findById(id)).thenReturn(Optional.of(rate));
        when(rates.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PayrollRateView view = service().updateStatus(id, ActiveStatus.ACTIVE);

        assertThat(view.status()).isEqualTo(ActiveStatus.ACTIVE);
        assertThat(rate.getStatus()).isEqualTo(ActiveStatus.ACTIVE);
    }

    @Test
    void updateStatus_unknownId_throwsResourceNotFound() {
        when(rates.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().updateStatus(UUID.randomUUID(), ActiveStatus.INACTIVE))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- bulkUpdateStatus(): partial success -----------------------------------------------------

    @Test
    void bulkUpdateStatus_unknownIdInsideABatch_becomesAFailure_notAnException_otherIdsStillSucceed() {
        UUID succeedsId = UUID.randomUUID();
        UUID unknownId = UUID.randomUUID();
        PayrollRate succeeds = new PayrollRate(PayrollRateType.STATUTORY_MIN_BONUS_PERCENT, new BigDecimal("8.3300"), LocalDate.of(2026, 1, 1));
        when(rates.findById(succeedsId)).thenReturn(Optional.of(succeeds));
        when(rates.findById(unknownId)).thenReturn(Optional.empty());
        when(rates.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BulkActionResult result = service().bulkUpdateStatus(Set.of(succeedsId, unknownId), ActiveStatus.INACTIVE);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).extracting(BulkActionFailure::id).containsExactly(unknownId);
        assertThat(result.failures().get(0).reason()).isEqualTo("Not found");
        assertThat(succeeds.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
    }

    @Test
    void bulkUpdateStatus_allSucceed_reportsFullSuccessAndNoFailures() {
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        PayrollRate first = new PayrollRate(PayrollRateType.GST_PERCENT, new BigDecimal("18.0000"), LocalDate.of(2026, 1, 1));
        PayrollRate second = new PayrollRate(PayrollRateType.PF_WAGE_CEILING, new BigDecimal("15000.0000"), LocalDate.of(2026, 1, 1));
        when(rates.findById(firstId)).thenReturn(Optional.of(first));
        when(rates.findById(secondId)).thenReturn(Optional.of(second));
        when(rates.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BulkActionResult result = service().bulkUpdateStatus(Set.of(firstId, secondId), ActiveStatus.INACTIVE);

        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.failures()).isEmpty();
        assertThat(first.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(second.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
    }

    // ---- list()/listCurrent(): sort validation is delegated to SortValidation, proven once at the
    // masterdata layer already - not re-proven here; this class focuses on THIS service's own rules.
}
