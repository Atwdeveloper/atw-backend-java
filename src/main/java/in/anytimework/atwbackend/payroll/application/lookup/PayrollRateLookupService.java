package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * The old statutory-rate lookup, kept as a thin adapter so today's engine and vacancy cost preview keep working
 * until steps 1e/1f replace them (plan §13). Since step 1c it reads the Statutory screen's tables (step 1a), not the
 * dropped {@code payroll_rate} table; every other setting moved to {@link PayrollSettingLookup}.
 *
 * <p><b>On/off follows the Statutory screen</b> (user decision 2026-12-21): when the category or the row is switched
 * off in the version in force on the date, or the row isn't in that version, the rate is 0 from that date. When no
 * version is in force at all, it THROWS {@link PayrollRateNotConfiguredException}, as a missing rate did before.</p>
 */
public interface PayrollRateLookupService {

    /**
     * The rate % (or, for {@link LegacyStatutoryRate#PF_WAGE_CEILING}, the ₹ ceiling) in force on {@code asOf}
     * (today when {@code null}).
     *
     * @throws PayrollRateNotConfiguredException when no version of the category is in force on that date, or the
     *                                           wage ceiling is asked for and the row has none
     */
    BigDecimal getRateValue(LegacyStatutoryRate rate, LocalDate asOf);
}
