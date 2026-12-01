package in.anytimework.atwbackend.vacancy.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * Small reference to the worker an application/assignment belongs to - mirrors
 * {@code DesignationRef}'s shape, trimmed to what {@code worker.application.lookup.WorkerSummary} itself
 * exposes.
 */
@Schema(description = "Small reference to the worker this application/assignment belongs to.")
public record WorkerRef(UUID id, String workerCode, String name) {
}
