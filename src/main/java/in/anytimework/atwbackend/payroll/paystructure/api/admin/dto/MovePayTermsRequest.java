package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.MovePayTermsCommand;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.UUID;

/**
 * "Move to a newer version" and its preview (payroll redesign step 2e). A missing scope, version or date is a 400
 * {@code VALIDATION_ERROR}; the rules (the date from tomorrow, an ACTIVE version, the reason to save) come back as 422
 * with the field to fix.
 */
@Schema(description = "Move the locked pay terms of one running vacancy, or of every running vacancy of a type, to a "
        + "newer ACTIVE Pay Structure version from a date.")
public record MovePayTermsRequest(
        @Schema(description = "VACANCY: one vacancy (send vacancyId). TYPE: every running vacancy of the version's "
                + "type (published, ending on or after effectiveFrom, with or without workers); send no vacancyId.",
                example = "VACANCY")
        @NotNull VacancyPayChangeScope scope,
        @Schema(description = "The vacancy, for scope VACANCY only.", nullable = true)
        UUID vacancyId,
        @Schema(description = "The ACTIVE Pay Structure version to move to: a newer version of the vacancy's own Pay "
                + "Structure, starting on or before effectiveFrom.")
        @NotNull UUID payStructureVersionId,
        @Schema(description = "The first day of the new terms: tomorrow (IST) or later, any day of the month, and "
                + "after the start of each vacancy's latest pay terms period.", example = "2027-02-01")
        @NotNull LocalDate effectiveFrom,
        @Schema(description = "Why (required to save; the preview doesn't need it). Kept for the audit trail; not sent "
                + "to companies.", example = "Moving to the new allowances of version 3")
        @Size(max = 500) String reason) {

    public MovePayTermsCommand toCommand() {
        return new MovePayTermsCommand(scope, vacancyId, payStructureVersionId, effectiveFrom, reason);
    }
}
