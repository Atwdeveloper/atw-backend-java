package in.anytimework.atwbackend.masterdata.application.lookup;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * {@code skillCategoryId} is nullable (mirrors {@code Designation#getSkillCategoryId} exactly - a
 * designation isn't required to carry a minimum-wage classification) - lets a consumer (e.g. the
 * vacancy module) resolve a designation's applicable {@code MinimumWageRate} (state x skill category)
 * without ever holding a direct JPA relationship into this module.
 *
 * <p>{@code maxDailyGrossPayCap} mirrors the matching {@code Designation} field exactly (nullable = no cap) - a
 * Super-Admin-only optional daily gross-pay ceiling the vacancy module checks at publish. The designation's
 * statutory switches (PF/ESIC/Gratuity) are not here: since V72 they are payroll's dated
 * {@code designation_statutory_setting} rows, read through payroll's {@code DesignationStatutoryLookup}.</p>
 */
public record DesignationSummary(UUID id, String name, UUID skillCategoryId, BigDecimal maxDailyGrossPayCap) {

    /** No gross-pay cap. */
    public DesignationSummary(UUID id, String name, UUID skillCategoryId) {
        this(id, name, skillCategoryId, null);
    }
}
