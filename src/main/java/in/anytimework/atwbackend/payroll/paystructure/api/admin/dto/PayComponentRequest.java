package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.ComponentDraft;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The component dialog's form (design §8.1 {@code PayComponentRequest}), shared by add (#7), edit (#8) and validate
 * (#9). Those requests carry these same properties flat, next to their own ({@code section},
 * {@code expectedRevision}, ...), so that a 422's {@code field} — {@code value}, {@code companyMin},
 * {@code startsAfterHours.defaultHours} — is exactly the request property to highlight. Each of them turns itself
 * into this record with {@code form()}, and {@link #toDraft()} is the ONE place a form becomes the rule checker's
 * {@link ComponentDraft}.
 *
 * <p><b>No business validation here, on purpose</b> (design D11): numbers are {@link BigDecimal} and nothing is
 * {@code @NotNull}, so "5 decimals", "1.5 hours" or "nothing typed" reach the rule checker and get the mockup's own
 * message (422) instead of a generic 400. The request records only cap sizes, to keep payloads sane: list and name
 * lengths, and {@link StructuralNumber} on every number (far beyond the business limits).</p>
 */
public record PayComponentRequest(
        String name,
        String payslipName,
        CalculationMethod calculationMethod,
        BigDecimal value,
        Boolean insidePayRate,
        BigDecimal companyMin,
        BigDecimal companyMax,
        Boolean countsAsWages,
        List<UUID> statutoryCategoryIds,
        List<UUID> baseComponentIds,
        Boolean applyBonusCeiling,
        PayEvent paidWhen,
        StartsAfterHours startsAfterHours
) {

    /**
     * Overtime Pay's "starts after" hours: all three are needed, as whole hours from 0 to 24 (design D11). Decimals
     * on purpose, so {@code 1.5} reaches the checker and gets its message.
     */
    @Schema(name = "PayComponentStartsAfterHours", description = "Overtime Pay's \"starts after\" hours: all "
            + "three are needed, as whole hours from 0 to 24. Decimals are accepted on purpose, so 1.5 reaches "
            + "the rule checker and gets its own message.")
    public record StartsAfterHours(
            @Schema(example = "1") @StructuralNumber BigDecimal defaultHours,
            @Schema(example = "0") @StructuralNumber BigDecimal minHours,
            @Schema(example = "4") @StructuralNumber BigDecimal maxHours) {
    }

    /** The form as the rule checker reads it. */
    public ComponentDraft toDraft() {
        return new ComponentDraft(name, payslipName, calculationMethod, value, insidePayRate, companyMin, companyMax,
                countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterHours == null ? null : startsAfterHours.defaultHours(),
                startsAfterHours == null ? null : startsAfterHours.minHours(),
                startsAfterHours == null ? null : startsAfterHours.maxHours());
    }
}
