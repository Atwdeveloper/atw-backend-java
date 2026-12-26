package in.anytimework.atwbackend.masterdata.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Always creates a new, independent version - there is no request type for editing an existing rate's value. The
 * same body asks for the impact preview ({@code POST /preview}), which saves nothing.
 */
public record CreateMinimumWageRateRequest(
        @Schema(description = "State this rate applies to.", example = "4b2f8e1a-6c3d-4f9a-9e21-7a5d3c8f10b2") @NotNull UUID stateId,
        @Schema(description = "Skill category this rate applies to.", example = "8c7b6a5d-4e3f-4d2c-9b1a-7f6e5d4c3b2a")
        @NotNull UUID skillCategoryId,
        @Schema(description = "Statutory minimum daily wage in INR. Up to 8 integer and 2 fraction digits.", example = "650.00")
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal minDailyRate,
        @Schema(description = "Date this version becomes effective: tomorrow or later (India date). A date that has "
                + "already started (today or earlier) is accepted only with `lateNotice: true`. A future date must not "
                + "collide with another ACTIVE rate for the same state + skill category on this exact date.",
                example = "2027-04-01")
        @NotNull LocalDate effectiveFrom,
        @Schema(nullable = true, description = "Save a late government notice: a rate for a date that has already "
                + "started (today or earlier). Super Admin only, and `reason` is required. When an ACTIVE rate already "
                + "starts on that exact date, the notice replaces it (that rate is switched off). Credits already made "
                + "from that date keep the old minimum wage: nothing is posted automatically, staff settle them by "
                + "hand. Omit or send `false` for a normal future-dated rate.", example = "false")
        Boolean lateNotice,
        @Schema(nullable = true, description = "Why the rate is saved, for example the government notification's "
                + "number and date. Optional for a future-dated rate, required for a late government notice. Trimmed; "
                + "blank counts as none. At most 500 characters. Also shown to the owners of the affected companies "
                + "in the change notice email.",
                example = "Labour Department notification F.12(3)/2026 of 20 Mar 2027")
        @Size(max = 500) String reason
) {

    /** A normal future-dated rate: no late-notice option, no reason. */
    public CreateMinimumWageRateRequest(UUID stateId, UUID skillCategoryId, BigDecimal minDailyRate, LocalDate effectiveFrom) {
        this(stateId, skillCategoryId, minDailyRate, effectiveFrom, null, null);
    }
}
