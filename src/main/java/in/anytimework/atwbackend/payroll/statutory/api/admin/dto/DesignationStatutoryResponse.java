package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.application.DesignationStatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.DesignationStatutoryView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Schema(description = "A designation's statutory switches on a date: every statutory category in tab order.")
public record DesignationStatutoryResponse(UUID designationId, String designationName, LocalDate asOf,
                                           List<Category> categories) {

    @Schema(name = "DesignationStatutoryCategory", description = "One statutory category for this designation.")
    public record Category(
            UUID statutoryCategoryId,
            @Schema(example = "EPF") String code,
            @Schema(example = "EPF") String name,
            @Schema(description = "The switch in force on `asOf`. With no row the category is On (the default).")
            boolean enabled,
            @Schema(description = "The row in force; absent when there is none (the category is then On, the "
                    + "default).")
            DesignationSwitchRowResponse current,
            @Schema(description = "Scheduled changes after `asOf`, oldest first.")
            List<DesignationSwitchRowResponse> upcoming) {

        static Category from(DesignationStatutoryCategoryView v) {
            return new Category(v.statutoryCategoryId(), v.code(), v.name(), v.enabled(),
                    DesignationSwitchRowResponse.from(v.current()),
                    v.upcoming().stream().map(DesignationSwitchRowResponse::from).toList());
        }
    }

    public static DesignationStatutoryResponse from(DesignationStatutoryView v) {
        return new DesignationStatutoryResponse(v.designationId(), v.designationName(), v.asOf(),
                v.categories().stream().map(Category::from).toList());
    }
}
