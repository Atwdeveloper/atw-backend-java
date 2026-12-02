package in.anytimework.atwbackend.payroll.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/** Sec 9.4: TRRN/challan are always a manual admin entry - see {@code PayrollMonthClose.recordChallanDetails}'s own Javadoc. */
public record RecordChallanDetailsRequest(
        @Schema(nullable = true) @Size(max = 50) String trrn,
        @Schema(nullable = true) @Size(max = 50) String challanNumber,
        @Schema(nullable = true) LocalDate challanFiledAt
) {
}
