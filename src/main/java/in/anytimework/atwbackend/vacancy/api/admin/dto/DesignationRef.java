package in.anytimework.atwbackend.vacancy.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * Small reference to the designation a vacancy is posted under - mirrors
 * {@code company.api.admin.dto.CompanyOwnerRef}'s shape, trimmed to what
 * {@code masterdata.application.lookup.DesignationSummary} itself exposes (a designation has no
 * separate "code" field, unlike a company).
 */
@Schema(description = "Small reference to the designation a vacancy is posted under.")
public record DesignationRef(UUID id, String name) {
}
