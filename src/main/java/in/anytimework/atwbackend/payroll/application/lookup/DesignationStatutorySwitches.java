package in.anytimework.atwbackend.payroll.application.lookup;

import java.util.Set;

/**
 * A designation's statutory switches on one date (plan §4.2 condition 3): the categories switched OFF, by their stable
 * code ({@code EPF}, {@code ESIC}, {@code GRATUITY}, …). Every other category is On ("no row = On").
 */
public record DesignationStatutorySwitches(Set<String> offCategoryCodes) {

    public static final String EPF = "EPF";
    public static final String ESIC = "ESIC";
    public static final String GRATUITY = "GRATUITY";

    public DesignationStatutorySwitches {
        offCategoryCodes = Set.copyOf(offCategoryCodes);
    }

    public static DesignationStatutorySwitches allOn() {
        return new DesignationStatutorySwitches(Set.of());
    }

    public boolean isOn(String categoryCode) {
        return !offCategoryCodes.contains(categoryCode);
    }

    public boolean epfOn() {
        return isOn(EPF);
    }

    public boolean esicOn() {
        return isOn(ESIC);
    }

    public boolean gratuityOn() {
        return isOn(GRATUITY);
    }
}
