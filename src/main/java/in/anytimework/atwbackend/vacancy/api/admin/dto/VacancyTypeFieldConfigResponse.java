package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldKey;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * One (vacancyType, fieldKey) row's current frontend-visibility configuration - mirrors
 * {@code vacancy.application.VacancyTypeFieldConfigView} field-for-field. Purely descriptive of the
 * vacancy create/edit form; the backend never enforces {@code visible} as a validation rule - a hidden
 * field's submitted value is still accepted.
 */
@Schema(description = "Whether one field should be shown on the vacancy create/edit form for one vacancy "
        + "type, and what to pre-fill when it is hidden. Purely descriptive of the frontend form - never "
        + "enforced as a backend validation rule.")
public record VacancyTypeFieldConfigResponse(
        UUID id,
        VacancyType vacancyType,
        VacancyTypeFieldKey fieldKey,
        boolean visible,
        @Schema(nullable = true, description = "Value to pre-fill when visible=false. Null means no default.") String defaultValue
) {
}
