package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.application.StatutoryChangeResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/** The result of every statutory write: the saved (or cancelled) version, plus warnings that did not block it. */
public record StatutoryChangeResponse(
        UUID categoryId,
        String categoryCode,
        String categoryName,
        StatutoryVersionResponse version,
        @Schema(description = "Things to check that did not block the save (e.g. a Paid by change, a later scheduled "
                + "change made from older values). Empty when there are none.")
        List<String> warnings
) {
    public static StatutoryChangeResponse from(StatutoryChangeResult r) {
        return new StatutoryChangeResponse(r.categoryId(), r.categoryCode(), r.categoryName(),
                StatutoryVersionResponse.from(r.version()), r.warnings());
    }
}
