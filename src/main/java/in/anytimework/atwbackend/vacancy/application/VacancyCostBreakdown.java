package in.anytimework.atwbackend.vacancy.application;

import java.math.BigDecimal;

/**
 * The result of {@link VacancyCostCalculator#calculate} - every amount already rounded to 2 decimal
 * places (see that method's Javadoc). {@code rate} is simply the vacancy's {@code payRate} echoed back
 * (rounded, in the vacancy's own pay period - never converted), included here so a caller has the whole
 * per-worker breakdown available in one place. {@code bonus}/{@code el} are the rupee amounts actually
 * owed (zero when the matching vacancy field is unset) - not the raw {@code bonusPercent}/
 * {@code elAmount} values themselves.
 *
 * <p>Package-private: not exposed outside {@code vacancy.application} - both {@code VacancyService.publish}
 * (to stamp {@link in.anytimework.atwbackend.vacancy.domain.Vacancy}'s snapshot columns) and
 * {@code VacancyService.costPreview} (the public, read-only cost-preview capability - see
 * {@link VacancyCostPreviewView}, the type actually exposed to callers) consume this the same way, so the
 * per-component formula is written exactly once regardless of whether the vacancy is still {@code DRAFT}
 * or already {@code PUBLISHED} - see {@code VacancyService.costPreview}'s own Javadoc for how the two
 * cases differ only in WHERE the pf/esi/gratuity percentages come from, never in this arithmetic.</p>
 */
record VacancyCostBreakdown(
        BigDecimal rate,
        BigDecimal bonus,
        BigDecimal el,
        BigDecimal employerPf,
        BigDecimal employerEsi,
        BigDecimal gratuity,
        BigDecimal subtotal
) {
}
