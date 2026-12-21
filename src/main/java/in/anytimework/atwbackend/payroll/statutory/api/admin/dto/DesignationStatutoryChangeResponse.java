package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.application.DesignationStatutoryChangeResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "The switches after the change (as of today), the toast, and any warnings.")
public record DesignationStatutoryChangeResponse(
        DesignationStatutoryResponse designation,
        @Schema(example = "From 01-Jan-2027, Apprentice: EPF Off. Until then the current switches stay.") String message,
        List<String> warnings) {

    public static DesignationStatutoryChangeResponse from(DesignationStatutoryChangeResult r) {
        return new DesignationStatutoryChangeResponse(DesignationStatutoryResponse.from(r.designation()), r.message(),
                r.warnings());
    }
}
