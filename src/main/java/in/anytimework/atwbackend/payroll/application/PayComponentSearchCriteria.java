package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.util.Set;

/** Listing filters for {@code AdminPayComponentController.list()} - a free-text {@code search} over code/name, unlike the effective-dated rate/setting listings, since a component genuinely has a name to search by (mirrors {@code IndustrySearchCriteria}'s shape, not the type-only shape an effective-dated rate's search criteria uses). */
public record PayComponentSearchCriteria(Set<ActiveStatus> statuses, String search) {
}
