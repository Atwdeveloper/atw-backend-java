package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The designation statutory switches (plan §4.2 condition 3; V72 moved them from masterdata's designation to
 * payroll), for the vacancy cost at publish and payroll credits (both read them through {@code PayRulesReader}).
 * One query per call.
 */
public interface DesignationStatutoryLookup {

    /** The switches in force on {@code date} ({@code null} = today). An unknown designation has none: all On. */
    DesignationStatutorySwitches switchesOn(UUID designationId, LocalDate date);
}
