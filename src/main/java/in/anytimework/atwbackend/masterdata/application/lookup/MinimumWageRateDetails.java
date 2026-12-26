package in.anytimework.atwbackend.masterdata.application.lookup;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One minimum wage rate row with what a change notice says about it (payroll redesign step 2d): its pair's names, its
 * status and late-notice facts, and the rate it changed from.
 *
 * @param id                the rate row
 * @param stateName         the state's name
 * @param skillCategoryName the skill category's name
 * @param minDailyRate      the row's minimum daily wage
 * @param effectiveFrom     the date the row starts
 * @param active            whether the row is ACTIVE (false once switched off, or replaced by a late notice)
 * @param lateNotice        whether it was saved as a late government notice
 * @param reason            why it was saved; {@code null} when none was given
 * @param replacesRateId    the row this late notice replaced, or {@code null}
 * @param rateBefore        the rate it changed from: the replaced row's rate when it replaced one, else the ACTIVE
 *                          rate in force the day before its date; {@code null} when none was in force
 */
public record MinimumWageRateDetails(UUID id, UUID stateId, String stateName, UUID skillCategoryId,
                                     String skillCategoryName, BigDecimal minDailyRate, LocalDate effectiveFrom,
                                     boolean active, boolean lateNotice, String reason, UUID replacesRateId,
                                     BigDecimal rateBefore) {
}
