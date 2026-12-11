package in.anytimework.atwbackend.company.application.lookup;

import java.util.UUID;

/**
 * Minimal, cross-module-safe view of a company - deliberately excludes {@code CompanyStatus} (a
 * {@code company.domain} type that must not leak across the module boundary through this interface)
 * and anything sensitive (GST/PAN, owner details). Mirrors
 * {@code masterdata.application.lookup.IndustrySummary}'s own minimal shape (id/name/code), which
 * likewise excludes its entity's status enum - {@link CompanyLookupService#exists} answers "does
 * this id exist at all", same as {@code IndustryLookupService.exists}/{@code DesignationLookupService.exists},
 * not "is it currently active/ACTIVE".
 *
 * <p>A consumer that genuinely needs to gate on company status (e.g. the vacancy module checking "is
 * this company still ACTIVE before accepting a new posting") extends {@link CompanyLookupService}
 * itself for that - see {@link CompanyLookupService#isActive} - rather than this record ever growing
 * a status field.</p>
 */
public record CompanySummary(UUID id, String companyCode, String name, UUID industryId) {
}
