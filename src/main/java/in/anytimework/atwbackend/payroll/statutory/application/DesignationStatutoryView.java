package in.anytimework.atwbackend.payroll.statutory.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** A designation's statutory switches on {@code asOf}: every category in tab order. */
public record DesignationStatutoryView(UUID designationId, String designationName, LocalDate asOf,
                                       List<DesignationStatutoryCategoryView> categories) {
}
