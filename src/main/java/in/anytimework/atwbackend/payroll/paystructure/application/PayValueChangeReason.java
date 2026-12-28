package in.anytimework.atwbackend.payroll.paystructure.application;

/**
 * Why one value of a vacancy's pay terms changes in a Super Admin's pay terms change (payroll redesign step 2e, plan
 * §18 AW-1): a "move to a newer version" or a "lock break". The preview, the save and the saved change list one
 * {@link PayValueChange} per changed value with one of these, so the admin sees why each number moves.
 *
 * <p>{@link #NEW_DEFAULT}, {@link #OUT_OF_LIMITS} and {@link #NOW_FIXED} also explain Overtime Pay's "starts after"
 * hours, which follow the same rule as the values on their own. When the value and the hours both change, the
 * value's reason is given.</p>
 *
 * <p><b>Stored contract.</b> The names are saved inside {@code vacancy_pay_change.details}
 * ({@link VacancyPayChangeDetails}) and returned by the API: never rename a value without migrating the stored
 * rows.</p>
 */
public enum PayValueChangeReason {

    /**
     * The vacancy's value was not a real company choice (it was the old version's default, or a value the company
     * couldn't set), so the new version's default applies.
     */
    NEW_DEFAULT,

    /** A real company choice that lies outside the new version's company limits: the new version's default applies. */
    OUT_OF_LIMITS,

    /**
     * The component is now worked out in another unit (another calculation method, or an Other Extra Pay paid for
     * another event): a value is never carried across a unit change (₹15 is not 15%), so the new default applies.
     */
    UNIT_CHANGED,

    /** The company could set this value before; the new version fixes it, so its fixed value applies. */
    NOW_FIXED,

    /**
     * A component the company can set in neither version (the Pay Structure fixes it) has another fixed value in the
     * new version.
     */
    FIXED_VALUE_CHANGED,

    /** The new version has a component the old one didn't have (or had switched off): its default applies. */
    NEW_COMPONENT,

    /** The new version no longer has the component (removed or switched off), so it is no longer paid. */
    DROPPED,

    /** A Super Admin set this value for this one vacancy (a lock break), inside the version's company limits. */
    BROKEN
}
