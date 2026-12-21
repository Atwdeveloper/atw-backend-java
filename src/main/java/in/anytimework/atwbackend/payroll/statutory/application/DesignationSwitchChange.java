package in.anytimework.atwbackend.payroll.statutory.application;

import java.util.UUID;

/** One category to switch On ({@code enabled = true}) or Off for a designation. */
public record DesignationSwitchChange(UUID statutoryCategoryId, Boolean enabled) {
}
