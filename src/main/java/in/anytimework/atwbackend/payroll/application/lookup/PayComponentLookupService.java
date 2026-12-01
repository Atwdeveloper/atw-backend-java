package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.util.Set;

/**
 * Public, read-only API for resolving which pay component codes are currently excluded from the
 * minimum-wage comparison base ({@code StatutoryHead.WAGE_BASE_TEST}) - i.e. "rate minus bonus minus EL",
 * a fixed formula from the governing spec, reproduced here as admin-editable data instead of hardcoded
 * logic. Other modules depend on this narrow type, never on {@code payroll.application.PayComponentService}
 * or {@code payroll.domain}'s repositories directly.
 */
public interface PayComponentLookupService {

    /**
     * The {@code code} of every {@code pay_component} currently flagged {@code excluded = true} for
     * {@code StatutoryHead.WAGE_BASE_TEST} as of {@code asOf} (defaults to today when {@code null}).
     * Empty, never throwing, when nothing is currently mapped for this head - unlike
     * {@link PayrollRateLookupService}, "nothing excluded" is a legitimate, ordinary outcome here, not a
     * configuration gap.
     */
    Set<String> wageBaseExcludedComponentCodes(LocalDate asOf);
}
