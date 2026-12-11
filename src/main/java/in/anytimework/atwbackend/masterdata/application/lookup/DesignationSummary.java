package in.anytimework.atwbackend.masterdata.application.lookup;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * {@code skillCategoryId} is nullable (mirrors {@code Designation#getSkillCategoryId} exactly - a
 * designation isn't required to carry a minimum-wage classification) - lets a consumer (e.g. the
 * vacancy module) resolve a designation's applicable {@code MinimumWageRate} (state x skill category)
 * without ever holding a direct JPA relationship into this module.
 *
 * <p>{@code pfEnabled}/{@code esicEnabled}/{@code gratuityEnabled}/{@code maxDailyGrossPayCap} mirror
 * the matching {@code Designation} fields exactly (same nullability/defaults) - a Super-Admin-only
 * per-designation override of employer statutory contributions and an optional daily gross-pay ceiling,
 * added so a consumer (e.g. the vacancy module's publish-time cost calculation) can read them without
 * ever holding a direct JPA relationship into this module, same reasoning as {@code skillCategoryId}
 * above.</p>
 */
public record DesignationSummary(UUID id, String name, UUID skillCategoryId, boolean pfEnabled,
                                  boolean esicEnabled, boolean gratuityEnabled, BigDecimal maxDailyGrossPayCap) {

    /**
     * Back-compat only, for a caller still constructing this record the way it looked before the four
     * statutory-settings fields existed (e.g. {@code vacancy.application.VacancyServiceTest}, a file
     * outside this module this change deliberately avoids touching) - defaults to the same values V50's
     * migration backfills every pre-existing {@code Designation} row to (every contribution on, no
     * cap). New code should call the canonical 7-arg constructor directly instead.
     */
    public DesignationSummary(UUID id, String name, UUID skillCategoryId) {
        this(id, name, skillCategoryId, true, true, true, null);
    }
}
