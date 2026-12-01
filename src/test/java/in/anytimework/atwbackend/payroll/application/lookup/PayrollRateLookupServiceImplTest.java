package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.domain.PayrollRate;
import in.anytimework.atwbackend.payroll.domain.PayrollRateRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.payroll.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingRepository;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the cross-module entry point (no Spring, no real DB) - mirrors
 * {@code MinimumWageRateLookupServiceImplTest}'s style, plus the "no active row" exception path this
 * service's contract deliberately adds (see {@link PayrollRateLookupService}'s own Javadoc for why it
 * throws instead of returning {@code Optional}, unlike every other {@code *LookupServiceImpl} in this
 * codebase).
 */
class PayrollRateLookupServiceImplTest {

    private static final Clock IST_CLOCK =
            Clock.fixed(Instant.parse("2026-03-31T20:00:00Z"), ZoneId.of("Asia/Kolkata")); // 2026-04-01 IST

    private final PayrollRateRepository rates = mock(PayrollRateRepository.class);
    private final PayrollSettingRepository settings = mock(PayrollSettingRepository.class);
    private final PayrollRateLookupServiceImpl service = new PayrollRateLookupServiceImpl(rates, settings, IST_CLOCK);

    // ---- getRateValue(): effective-dating resolution -------------------------------------------

    @Test
    void getRateValue_withNullAsOf_defaultsToTodayInTheClocksZone() {
        when(rates.findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(any(), any(), any()))
                .thenReturn(Optional.of(new PayrollRate(PayrollRateType.GST_PERCENT, new BigDecimal("18.0000"), LocalDate.of(2026, 1, 1))));

        BigDecimal result = service.getRateValue(PayrollRateType.GST_PERCENT, null);

        assertThat(result).isEqualByComparingTo("18.0000");
        verify(rates).findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(PayrollRateType.GST_PERCENT), eq(ActiveStatus.ACTIVE), eq(LocalDate.of(2026, 4, 1)));
    }

    @Test
    void getRateValue_withExplicitAsOf_passesItThroughUnchanged() {
        LocalDate explicitDate = LocalDate.of(2026, 6, 15);
        when(rates.findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(any(), any(), any()))
                .thenReturn(Optional.of(new PayrollRate(PayrollRateType.STANDARD_MONTH_DAYS, new BigDecimal("26.0000"), LocalDate.of(2026, 1, 1))));

        service.getRateValue(PayrollRateType.STANDARD_MONTH_DAYS, explicitDate);

        verify(rates).findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(PayrollRateType.STANDARD_MONTH_DAYS), eq(ActiveStatus.ACTIVE), eq(explicitDate));
    }

    // ---- getRateValue(): the "no active row" exception path - never a silent null/zero ----------

    @Test
    void getRateValue_noActiveRowEffectiveAsOfDate_throwsPayrollRateNotConfigured() {
        when(rates.findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(any(), any(), any()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getRateValue(PayrollRateType.GRATUITY_PERCENT, LocalDate.of(2020, 1, 1)))
                .isInstanceOf(PayrollRateNotConfiguredException.class)
                .hasMessageContaining("GRATUITY_PERCENT");
    }

    // ---- getSettingValue(): effective-dating resolution ------------------------------------------

    @Test
    void getSettingValue_withNullAsOf_defaultsToTodayInTheClocksZone() {
        when(settings.findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(any(), any(), any()))
                .thenReturn(Optional.of(new PayrollSetting(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, "WARN", LocalDate.of(2026, 1, 1))));

        String result = service.getSettingValue(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, null);

        assertThat(result).isEqualTo("WARN");
        verify(settings).findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), eq(ActiveStatus.ACTIVE), eq(LocalDate.of(2026, 4, 1)));
    }

    // ---- getSettingValue(): the "no active row" exception path -----------------------------------

    @Test
    void getSettingValue_noActiveRowEffectiveAsOfDate_throwsPayrollRateNotConfigured() {
        when(settings.findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(any(), any(), any()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getSettingValue(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, LocalDate.of(2020, 1, 1)))
                .isInstanceOf(PayrollRateNotConfiguredException.class)
                .hasMessageContaining("GROSS_PAY_CAP_ENFORCEMENT");
    }
}
