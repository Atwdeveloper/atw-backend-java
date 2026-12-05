package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

public record PayrollMonthCloseView(
        UUID id,
        UUID companyId,
        YearMonth yearMonth,
        PayrollMonthCloseState state,
        Instant earningsClosedAt,
        Instant fullyClosedAt,
        String trrn,
        String challanNumber,
        LocalDate challanFiledAt,
        int creditsAdvanced
) {
}
