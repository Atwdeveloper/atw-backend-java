package in.anytimework.atwbackend.wallet.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

/** One credit on a worker's Earnings page ({@code GET /api/v1/admin/wallet/workers/{workerId}/earnings}). */
public record EarningLineResponse(
        UUID creditId,
        @Schema(description = "The day worked; for a month-end adjustment, the last employed day of the month it "
                + "adjusts.")
        LocalDate creditDate,
        @Schema(description = "The month the credit is paid in (its pay slip).", example = "2026-12")
        YearMonth payrollMonth,
        UUID companyId,
        @Schema(description = "The company's name; \"Unknown company\" when the company is deleted.")
        String companyName,
        @Schema(description = "The kind of credit, for example DAY, SALARY_DAY, OVERTIME or CORRECTION.")
        String creditType,
        @Schema(description = "HELD (trial pay waiting for the trial's outcome), PENDING (Salary pay waiting for its "
                + "release) or RELEASED (the worker's pay, withdrawable).")
        String status,
        @Schema(description = "The credit's net pay as stored: 6 decimals, either sign (a correction can be below 0). "
                + "A single credit is never rounded, so a month's lines need not add up to its rounded total.",
                example = "612.903226")
        BigDecimal netAmount,
        @Schema(nullable = true, description = "When it was released; left out unless RELEASED.") Instant releasedAt,
        @Schema(nullable = true, description = "AT_ONCE, MONTH_RELEASE or EXIT; left out unless RELEASED.")
        String releaseKind,
        @Schema(description = "Whether the day is in the vacancy's trial window.") boolean trial
) {

    public static EarningLineResponse from(WorkerEarningsLookup.EarningLine line) {
        return new EarningLineResponse(line.creditId(), line.creditDate(), line.payrollMonth(), line.companyId(),
                line.companyName(), line.creditType(), line.status(), line.netAmount(), line.releasedAt(),
                line.releaseKind(), line.trial());
    }
}
