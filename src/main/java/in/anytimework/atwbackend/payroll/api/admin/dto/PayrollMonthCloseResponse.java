package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

public record PayrollMonthCloseResponse(
        UUID id, UUID companyId, YearMonth yearMonth, PayrollMonthCloseState state, Instant earningsClosedAt,
        Instant fullyClosedAt, String trrn, String challanNumber, LocalDate challanFiledAt, int creditsAdvanced
) {
    public static PayrollMonthCloseResponse from(PayrollMonthCloseView v) {
        return new PayrollMonthCloseResponse(v.id(), v.companyId(), v.yearMonth(), v.state(), v.earningsClosedAt(),
                v.fullyClosedAt(), v.trrn(), v.challanNumber(), v.challanFiledAt(), v.creditsAdvanced());
    }
}
