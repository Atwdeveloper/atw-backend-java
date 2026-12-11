package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.uniform.domain.UniformSetting;
import in.anytimework.atwbackend.uniform.domain.UniformSettingRepository;
import in.anytimework.atwbackend.uniform.domain.UniformSettingType;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Pure unit tests (no Spring context, no DB) for {@link UniformSettingService} - append-only, effective-dated settings. */
class UniformSettingServiceTest {

    private final UniformSettingRepository settings = mock(UniformSettingRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneId.of("Asia/Kolkata"));

    private UniformSettingService service() {
        return new UniformSettingService(settings, clock);
    }

    @Test
    void create_duplicateActiveSettingSameTypeAndDate_throwsConflict() {
        LocalDate effectiveFrom = LocalDate.of(2026, 1, 1);
        when(settings.existsBySettingTypeAndEffectiveFromAndStatus(
                UniformSettingType.FREE_UNITS_PER_YEAR, effectiveFrom, ActiveStatus.ACTIVE)).thenReturn(true);

        assertThatThrownBy(() -> service().create(new CreateUniformSettingCommand(UniformSettingType.FREE_UNITS_PER_YEAR, 3, effectiveFrom)))
                .isInstanceOf(ConflictException.class);
        verify(settings, never()).save(any());
    }

    @Test
    void create_happyPath_startsActive() {
        when(settings.existsBySettingTypeAndEffectiveFromAndStatus(any(), any(), any())).thenReturn(false);
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UniformSettingView view = service().create(new CreateUniformSettingCommand(
                UniformSettingType.MIN_DAYS_WORKED_FOR_FIRST_FREE, 10, LocalDate.of(2026, 1, 1)));

        assertThat(view.settingValue()).isEqualTo(10);
        assertThat(view.status()).isEqualTo(ActiveStatus.ACTIVE);
    }

    @Test
    void updateStatus_toInactive_deactivates() {
        UUID id = UUID.randomUUID();
        when(settings.findById(id)).thenReturn(Optional.of(
                new UniformSetting(UniformSettingType.FREE_UNITS_PER_YEAR, 2, LocalDate.of(2026, 1, 1))));
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UniformSettingView view = service().updateStatus(id, ActiveStatus.INACTIVE);

        assertThat(view.status()).isEqualTo(ActiveStatus.INACTIVE);
    }

    @Test
    void get_unknownId_throwsResourceNotFound() {
        UUID id = UUID.randomUUID();
        when(settings.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().get(id)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void listCurrent_resolvesOneRowPerType_andOmitsATypeWithNoActiveRow() {
        LocalDate asOf = LocalDate.of(2026, 6, 15);
        when(settings.findFirstBySettingTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(UniformSettingType.MIN_DAYS_WORKED_FOR_FIRST_FREE), eq(ActiveStatus.ACTIVE), eq(asOf)))
                .thenReturn(Optional.of(new UniformSetting(UniformSettingType.MIN_DAYS_WORKED_FOR_FIRST_FREE, 7, LocalDate.of(2026, 1, 1))));
        when(settings.findFirstBySettingTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(UniformSettingType.FREE_UNITS_PER_YEAR), eq(ActiveStatus.ACTIVE), eq(asOf)))
                .thenReturn(Optional.empty());

        List<UniformSettingView> result = service().listCurrent(asOf);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).settingType()).isEqualTo(UniformSettingType.MIN_DAYS_WORKED_FOR_FIRST_FREE);
    }
}
