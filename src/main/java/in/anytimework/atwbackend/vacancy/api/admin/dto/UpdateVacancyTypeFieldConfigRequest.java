package in.anytimework.atwbackend.vacancy.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * Body for {@code PUT .../type-field-config/{vacancyType}/{fieldKey}} - the (vacancyType, fieldKey)
 * pair itself is given in the URL path, never repeated in this body. Every pair always has exactly one
 * existing row (seeded by {@code V45__vacancy.sql}), so this is always an in-place update - see
 * {@code vacancy.application.VacancyTypeFieldConfigService#upsert}'s Javadoc.
 */
@Schema(description = "New visible/defaultValue for one (vacancyType, fieldKey) pair.")
public record UpdateVacancyTypeFieldConfigRequest(
        @Schema(description = "Whether this field should be shown on the create/edit form for this vacancy type.")
        boolean visible,
        @Schema(description = "Value to pre-fill when visible=false. Null/omitted means no default.",
                example = "08:00", nullable = true) @Size(max = 255) String defaultValue
) {
}
