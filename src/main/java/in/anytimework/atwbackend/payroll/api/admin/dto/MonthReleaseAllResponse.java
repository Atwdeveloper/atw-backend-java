package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.MonthReleaseAllView;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.YearMonth;
import java.util.List;

/** What "Release last month" for every company did (see {@link MonthReleaseAllView}). */
public record MonthReleaseAllResponse(
        @Schema(description = "The payroll month released.", example = "2026-12")
        YearMonth yearMonth,
        @Schema(description = "The companies whose month this call released.")
        int companiesReleased,
        @Schema(description = "The companies whose month was already released (or fully closed) before this call.")
        int companiesAlreadyReleased,
        @Schema(description = "How many PENDING credits became RELEASED, over every company.")
        int creditsReleased,
        @Schema(description = "One per company that failed: its id and the reason (a business rule's own message, or "
                + "\"Unexpected error; see the server log.\"). The other companies were still released.")
        List<BulkActionFailure> failures
) {
    public static MonthReleaseAllResponse from(MonthReleaseAllView v) {
        return new MonthReleaseAllResponse(v.yearMonth(), v.companiesReleased(), v.companiesAlreadyReleased(),
                v.creditsReleased(), v.failures());
    }
}
