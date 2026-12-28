package in.anytimework.atwbackend.masterdata.application.lookup;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Public, read-only API for resolving the statutory minimum wage. Other modules (vacancy, payroll,
 * ...) depend on this narrow type, never on {@code MinimumWageRateService} directly - e.g. to
 * validate a proposed pay rate against the applicable floor for a vacancy's state/skill category.
 * Returns empty rather than throwing when nothing is configured yet for that pair - it's the
 * caller's business decision how to treat "no rate configured", not this module's.
 */
public interface MinimumWageRateLookupService {

    Optional<MinimumWageRateSummary> resolve(UUID stateId, UUID skillCategoryId, LocalDate asOf);

    /**
     * One rate row with what a change notice says about it (payroll redesign step 2d): names, status, late-notice
     * facts and the rate it changed from (see {@link MinimumWageRateDetails#rateBefore()}). Empty when no such row.
     */
    Optional<MinimumWageRateDetails> details(UUID rateId);

    /**
     * The ids of every row of one (state, skill category) pair, whatever its status, oldest date first: a credit pins
     * the rate row it used, so these find the credits a late notice touches (step 2d). Empty when the pair has none.
     */
    List<UUID> rateIdsOf(UUID stateId, UUID skillCategoryId);

    /** The date of the pair's first ACTIVE row strictly after {@code after}; empty when no later rate is saved. */
    Optional<LocalDate> nextActiveFrom(UUID stateId, UUID skillCategoryId, LocalDate after);
}
