package in.anytimework.atwbackend.vacancy.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The per-worker cost breakdown plus a grand total for this vacancy's CURRENT {@code headcountRequired}
 * - returned by {@code VacancyService.costPreview}. {@code headcountRequired} is always read live (never
 * a stored, pre-multiplied figure - see {@link in.anytimework.atwbackend.vacancy.domain.Vacancy}'s class
 * Javadoc on {@code costBeforeFeePerWorkerSnapshot}), so {@code grandTotal} always reflects this
 * vacancy's CURRENT headcount even if it changed after publish.
 *
 * <p>Works identically for a {@code DRAFT} vacancy (every percentage freshly resolved from today's
 * rates/designation flags) and a {@code PUBLISHED} one (the percentages are the ones frozen at publish
 * time) - see {@code VacancyService.costPreview}'s own Javadoc for exactly how the two differ (only in
 * WHERE the percentages come from, never in the per-component formula, which is
 * {@link VacancyCostCalculator#calculate} either way).</p>
 */
public record VacancyCostPreviewView(
        UUID vacancyId,
        int headcountRequired,
        BigDecimal rate,
        BigDecimal bonus,
        BigDecimal el,
        BigDecimal employerPf,
        BigDecimal employerEsi,
        BigDecimal gratuity,
        BigDecimal perWorkerSubtotal,
        BigDecimal grandTotal
) {
}
