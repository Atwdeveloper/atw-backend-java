package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A vacancy's cost - returned by {@code VacancyService.costPreview}: payroll's quote for one worker (one month for
 * Salary, one shift otherwise) and {@code totalForHeadcount}, the quote's {@code totals.grandTotal} times the
 * vacancy's CURRENT {@code headcountRequired} (always read live, never stored - headcount can increase after publish).
 *
 * @param locked {@code true} once published: the quote uses the Pay Structure version and values payroll locked at
 *               publish; {@code false} for a DRAFT, quoted on today's version
 */
public record VacancyCostPreviewView(
        UUID vacancyId,
        int headcountRequired,
        boolean locked,
        VacancyPayQuote quote,
        BigDecimal totalForHeadcount
) {
}
