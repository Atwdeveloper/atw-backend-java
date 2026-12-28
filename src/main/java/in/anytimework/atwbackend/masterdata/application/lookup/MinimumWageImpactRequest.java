package in.anytimework.atwbackend.masterdata.application.lookup;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * The minimum wage change a {@link MinimumWageImpactPort} works out the impact of: a (state, skill category) pair's
 * rate from {@code effectiveFrom}, before and after.
 *
 * @param stateId         the state
 * @param skillCategoryId the skill category
 * @param effectiveFrom   the date the new rate starts (today or earlier for a late government notice)
 * @param lateNotice      whether it is a late government notice (its date has already started)
 * @param rateBefore      the rate in force on that date until now: the replaced row's rate when the notice replaces
 *                        one; {@code null} when no rate was in force
 * @param rateAfter       the new minimum daily wage
 */
public record MinimumWageImpactRequest(UUID stateId, UUID skillCategoryId, LocalDate effectiveFrom, boolean lateNotice,
                                       BigDecimal rateBefore, BigDecimal rateAfter) {

    public MinimumWageImpactRequest {
        Objects.requireNonNull(stateId, "stateId");
        Objects.requireNonNull(skillCategoryId, "skillCategoryId");
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        Objects.requireNonNull(rateAfter, "rateAfter");
    }
}
