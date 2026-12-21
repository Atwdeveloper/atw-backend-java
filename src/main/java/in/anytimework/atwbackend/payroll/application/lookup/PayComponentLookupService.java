package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.util.Set;

/**
 * Public, read-only API for resolving which pay component codes are currently excluded from the
 * minimum-wage comparison base ({@code StatutoryHead.WAGE_BASE_TEST}) - i.e. "rate minus bonus minus EL",
 * a fixed formula from the governing spec, stored as data in the OLD pay component tables. That data is
 * legacy and read-only since payroll redesign step 1b: V69 renamed the tables to {@code legacy_*} and step 1b
 * deleted their admin API, so the codes no longer change. The old engine (vacancy publish and
 * {@code PayrollCreditService}) still calls this until step 1f replaces it with the Pay Structure engine and
 * deletes this interface. Other modules depend on this narrow type, never on {@code payroll.domain}'s
 * repositories directly.
 */
public interface PayComponentLookupService {

    /**
     * The {@code code} of every {@code legacy_pay_component} currently flagged {@code excluded = true} for
     * {@code StatutoryHead.WAGE_BASE_TEST} as of {@code asOf} (defaults to today when {@code null}).
     * Empty, never throwing, when nothing is currently mapped for this head - unlike
     * {@link PayrollRateLookupService}, "nothing excluded" is a legitimate, ordinary outcome here, not a
     * configuration gap.
     */
    Set<String> wageBaseExcludedComponentCodes(LocalDate asOf);
}
