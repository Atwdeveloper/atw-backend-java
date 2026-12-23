package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Public, read-only API for the Payroll Settings in force on a date (plan §4.4, §8.1, §12): attendance, vacancy and
 * the credit writer's deduction walls read their settings here, never the settings tables.
 *
 * <p>Every method THROWS {@link PayrollRateNotConfiguredException} (HTTP 500, {@code PAYROLL_RATE_NOT_CONFIGURED})
 * when the key has no value on the date, or the key is not of the type asked for: a missing setting is a
 * configuration gap, never a silent zero. Don't call these inside a transaction that catches the exception and goes
 * on: the exception crossing this {@code @Transactional} proxy marks the caller's transaction rollback-only (commit
 * 0309b4b). Payroll's own code that must report a missing value instead reads
 * {@code payroll.settings.application.PayrollSettingReader}, which returns {@code Optional}.</p>
 */
public interface PayrollSettingLookup {

    /**
     * A number setting's value on {@code asOf} (today when {@code null}).
     *
     * @throws PayrollRateNotConfiguredException when there is none, or {@code key} is not a number setting
     */
    BigDecimal getNumber(PayrollSettingKey key, LocalDate asOf);

    /**
     * A choice setting's token on {@code asOf} (today when {@code null}), e.g. {@code BLOCK}.
     *
     * @throws PayrollRateNotConfiguredException when there is none, or {@code key} is not a choice setting
     */
    String getChoice(PayrollSettingKey key, LocalDate asOf);

    /**
     * The night shift window on {@code asOf} (today when {@code null}).
     *
     * @throws PayrollRateNotConfiguredException when there is none
     */
    NightShiftWindow getNightShiftWindow(LocalDate asOf);
}
