package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Public, read-only API for resolving a currently-effective payroll statutory rate or policy setting.
 * Other modules depend on this narrow type, never on {@code payroll.application.PayrollRateService}/
 * {@code PayrollSettingService} or {@code payroll.domain}'s repositories directly - same boundary
 * {@code masterdata.application.lookup.MinimumWageRateLookupService} establishes for its module.
 *
 * <p>Unlike {@code MinimumWageRateLookupService.resolve} (which returns {@code Optional}, leaving "missing"
 * to the caller's judgment), both methods here THROW {@link PayrollRateNotConfiguredException} when
 * nothing is configured as of the given date, and never return {@code null} or a silent zero - a missing
 * statutory payroll rate is always a configuration bug, never a valid business outcome a caller should be
 * left to interpret for itself (see that exception's own Javadoc).</p>
 */
public interface PayrollRateLookupService {

    /**
     * The value of {@code type} currently in force as of {@code asOf} (defaults to today when
     * {@code null}).
     *
     * @throws PayrollRateNotConfiguredException if no {@code ACTIVE} row's {@code effectiveFrom} is on or before {@code asOf}
     */
    BigDecimal getRateValue(PayrollRateType type, LocalDate asOf);

    /**
     * The value of {@code key} currently in force as of {@code asOf} (defaults to today when
     * {@code null}).
     *
     * @throws PayrollRateNotConfiguredException if no {@code ACTIVE} row's {@code effectiveFrom} is on or before {@code asOf}
     */
    String getSettingValue(PayrollSettingKey key, LocalDate asOf);
}
