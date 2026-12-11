package in.anytimework.atwbackend.payroll.domain;

import org.springframework.modulith.NamedInterface;

/**
 * Which admin-configurable payroll policy switch a {@link PayrollSetting} row represents - unlike
 * {@link PayrollRateType} (a numeric constant), each key's value is one of a small, fixed set of string
 * tokens whose meaning is specific to that key (see {@link PayrollSetting}'s Javadoc for how the allowed
 * values are enforced).
 *
 * <p>Only one key exists this phase. A future key is added by (1) a new constant here and (2) a new
 * migration that extends {@code payroll_setting}'s {@code chk_payroll_setting_value} CHECK constraint with
 * that key's own allowed values (see {@code V49__payroll.sql}'s migration comment) - this migration itself
 * never needs to change.</p>
 *
 * <p>Explicitly annotated {@code @NamedInterface("api")}, same reasoning as {@link PayrollRateType}:
 * {@code PayrollRateLookupService#getSettingValue} takes this type as a parameter.</p>
 */
@NamedInterface("api")
public enum PayrollSettingKey {

    /**
     * Whether exceeding the configured gross-pay cap during a payroll run only warns ({@code WARN}) or
     * blocks the run ({@code BLOCK}). Allowed values: {@code WARN}, {@code BLOCK}. Seeded as {@code WARN}
     * (the governing spec's own stated pilot default) - see {@code V49__payroll.sql}.
     */
    GROSS_PAY_CAP_ENFORCEMENT
}
