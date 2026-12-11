package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingRepository;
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

/** Pure unit tests (no Spring context, no DB) for {@link PayrollSettingService} - mirrors {@link PayrollRateServiceTest}'s shape exactly. */
class PayrollSettingServiceTest {

    private final PayrollSettingRepository settings = mock(PayrollSettingRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private PayrollSettingService service() {
        return new PayrollSettingService(settings, clock);
    }

    @Test
    void create_success_savesAnActiveRowAndReturnsIt() {
        LocalDate effectiveFrom = LocalDate.of(2026, 12, 1);
        when(settings.existsBySettingKeyAndEffectiveFromAndStatus(
                PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, effectiveFrom, ActiveStatus.ACTIVE)).thenReturn(false);
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PayrollSettingView view = service().create(
                new CreatePayrollSettingCommand(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, "BLOCK", effectiveFrom));

        assertThat(view.settingKey()).isEqualTo(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT);
        assertThat(view.settingValue()).isEqualTo("BLOCK");
        assertThat(view.status()).isEqualTo(ActiveStatus.ACTIVE);
        verify(settings).save(any());
    }

    @Test
    void create_rejectsADuplicateActiveVersionForTheSameKeyAndEffectiveDate() {
        LocalDate effectiveFrom = LocalDate.of(2026, 12, 1);
        when(settings.existsBySettingKeyAndEffectiveFromAndStatus(
                PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, effectiveFrom, ActiveStatus.ACTIVE)).thenReturn(true);

        assertThatThrownBy(() -> service().create(
                new CreatePayrollSettingCommand(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, "WARN", effectiveFrom)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already exists");

        verify(settings, never()).save(any());
    }

    @Test
    void updateStatus_toInactive_deactivatesAnActiveSetting() {
        PayrollSetting setting = new PayrollSetting(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, "WARN", LocalDate.of(2026, 1, 1));
        UUID id = UUID.randomUUID();
        when(settings.findById(id)).thenReturn(Optional.of(setting));
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PayrollSettingView view = service().updateStatus(id, ActiveStatus.INACTIVE);

        assertThat(view.status()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(setting.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
    }

    @Test
    void updateStatus_unknownId_throwsResourceNotFound() {
        when(settings.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().updateStatus(UUID.randomUUID(), ActiveStatus.INACTIVE))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void bulkUpdateStatus_unknownIdInsideABatch_becomesAFailure_notAnException_otherIdsStillSucceed() {
        UUID succeedsId = UUID.randomUUID();
        UUID unknownId = UUID.randomUUID();
        PayrollSetting succeeds = new PayrollSetting(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, "WARN", LocalDate.of(2026, 1, 1));
        when(settings.findById(succeedsId)).thenReturn(Optional.of(succeeds));
        when(settings.findById(unknownId)).thenReturn(Optional.empty());
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BulkActionResult result = service().bulkUpdateStatus(Set.of(succeedsId, unknownId), ActiveStatus.INACTIVE);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).hasSize(1);
        assertThat(succeeds.getStatus()).isEqualTo(ActiveStatus.INACTIVE);
    }
}
