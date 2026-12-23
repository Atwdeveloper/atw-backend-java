package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

@Schema(description = "This vacancy's cost from the payroll engine: the quote for one worker (one month for Salary, "
        + "one shift for Daily, Hourly and Piece Rate) and a total for the CURRENT headcountRequired. A DRAFT is quoted "
        + "on today's Pay Structure version with its picks; a published vacancy on the version and values locked at "
        + "publish.")
public record VacancyCostPreviewResponse(
        UUID vacancyId,
        int headcountRequired,
        @Schema(description = "true once published: the locked version and values are used.") boolean locked,
        @Schema(description = "The same quote as POST /api/v1/admin/payroll/cost-preview: lines, statutory rows, "
                + "totals (grandTotal = the company's bill for one worker, with fee and GST), overtime, paid per "
                + "event, the minimum-wage check, blocks and warnings.") VacancyPayQuote quote,
        @Schema(description = "quote.totals.grandTotal x headcountRequired.", example = "125000.00")
        BigDecimal totalForHeadcount
) {
}
