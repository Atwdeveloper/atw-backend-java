package in.anytimework.atwbackend.vacancy.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * Small reference to the company a vacancy belongs to - mirrors
 * {@code company.api.admin.dto.CompanyOwnerRef}'s shape exactly.
 *
 * <p><strong>Known limitation, flagged for the developer:</strong> {@code companyCode} is always
 * {@code null} this phase. {@code vacancy.application.VacancyView} (built by a prior stage; not
 * modified by this one) only batch-resolves the company's display NAME for the vacancy list/detail
 * endpoints (see {@code VacancyService}'s private {@code resolveCompanyNames}), not its code, so there
 * is no data to populate this field from without either (a) adding a per-row/controller-level lookup
 * that would duplicate - outside the service layer - the batching {@code VacancyService} already does,
 * or (b) changing {@code VacancyService}/{@code VacancyView} themselves, which is out of this stage's
 * scope. The field is kept in the shape (rather than dropped to a 2-field ref like {@link DesignationRef})
 * to match this codebase's established {@code *Ref} convention and avoid a breaking shape change later.
 * If a caller needs it populated, the tiny, zero-extra-query follow-up is to have
 * {@code VacancyService}'s existing batch company-name resolution also capture
 * {@code CompanySummary.companyCode()} (already returned by the same {@code CompanyLookupService.get}
 * call) and thread it through {@code VacancyView}.</p>
 */
@Schema(description = "Small reference to the company a vacancy belongs to. companyCode is reserved for "
        + "a future enhancement and is always null this phase - only id/name are currently populated.")
public record CompanyRef(
        UUID id,
        @Schema(description = "Always null this phase - see CompanyRef's class Javadoc.", nullable = true) String companyCode,
        String name
) {
}
