package in.anytimework.atwbackend.payroll.statutory.application;

import java.util.List;
import java.util.UUID;

/**
 * One statutory category for one designation on a date.
 *
 * @param enabled  the switch in force on the date
 * @param current  the row in force, or {@code null} when there is none (On, the default)
 * @param upcoming the live rows after the date, oldest first
 */
public record DesignationStatutoryCategoryView(UUID statutoryCategoryId, String code, String name, boolean enabled,
                                               DesignationSwitchRowView current, List<DesignationSwitchRowView> upcoming) {
}
