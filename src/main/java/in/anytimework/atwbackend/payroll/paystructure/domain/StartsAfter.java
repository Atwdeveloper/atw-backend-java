package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * Overtime Pay's "starts after" hours (plan §4.1; spec §7.3's minimum overtime of 1, 2, 3 or 4 hours), in whole
 * hours (design D11): the default the company starts from, and the lower and upper limits it may choose between.
 * Only Overtime Pay has it.
 *
 * <p>No checks in here on purpose: the rule checker must be able to see a wrong combination (for example a lower
 * limit above the default) and report it with its message, so this record accepts any numbers. The database CHECKs
 * on {@code pay_structure_component.starts_after_hours_*} are the last line of defence.</p>
 */
public record StartsAfter(int defaultHours, int minHours, int maxHours) {
}
