package in.anytimework.atwbackend.payroll.statutory.domain;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One statutory row as the old-engine adapter needs it: the version in force on a date, plus the asked-for row's
 * settings in that version. Read by {@link StatutoryCategoryVersionRepository#findLegacyRate}; deleted with the
 * adapter in step 1f.
 */
public interface LegacyStatutoryRateRow {

    /** Whether the whole category is on in the version in force. */
    Boolean getCategoryActive();

    /** The row's identity; {@code null} when the category has no row at that display order. */
    UUID getComponentId();

    /** Whether the row is on in that version; {@code null} when the row is not part of that version. */
    Boolean getRowActive();

    BigDecimal getRatePercent();

    BigDecimal getWageCeiling();
}
