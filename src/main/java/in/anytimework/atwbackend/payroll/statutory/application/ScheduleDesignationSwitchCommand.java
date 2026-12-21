package in.anytimework.atwbackend.payroll.statutory.application;

import java.time.LocalDate;
import java.util.List;

/** "Change from a date" for one designation's statutory switches: one or more categories, one future date, a reason. */
public record ScheduleDesignationSwitchCommand(LocalDate effectiveFrom, String reason, List<DesignationSwitchChange> switches) {
}
