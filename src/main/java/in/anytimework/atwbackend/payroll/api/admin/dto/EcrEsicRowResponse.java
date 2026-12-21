package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.EcrEsicRowView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * One worker's spec §9.4 ECR / ESIC file data for one company and month (see {@link EcrEsicRowView}): the correct data,
 * not an upload-ready government-portal file.
 */
public record EcrEsicRowResponse(
        UUID workerId,
        String workerCode,
        String workerName,
        @Schema(description = "Empty when no UAN is on file (also raised as a MISSING_UAN worklist item).",
                nullable = true)
        String uanNumber,
        @Schema(description = "Empty when no ESIC number is on file (also raised as a MISSING_ESIC worklist item).",
                nullable = true)
        String esicNumber,
        @Schema(description = "One per (category, report field, payer), EPF first then ESIC: wages = the bases the "
                + "rates were applied to, amount = the contributions, both month totals rounded up to the paisa.")
        List<EcrEsicRowView.Field> fields
) {
    public static EcrEsicRowResponse from(EcrEsicRowView v) {
        return new EcrEsicRowResponse(v.workerId(), v.workerCode(), v.workerName(), v.uanNumber(), v.esicNumber(),
                v.fields());
    }
}
