package in.anytimework.atwbackend.payroll.statutory.application;

import java.util.List;

/** The switches after a change (as of today), the toast, and any warnings. */
public record DesignationStatutoryChangeResult(DesignationStatutoryView designation, String message, List<String> warnings) {
}
