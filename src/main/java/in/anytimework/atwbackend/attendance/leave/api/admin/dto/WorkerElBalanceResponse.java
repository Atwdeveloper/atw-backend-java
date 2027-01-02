package in.anytimework.atwbackend.attendance.leave.api.admin.dto;

import in.anytimework.atwbackend.attendance.leave.application.WorkerElBalanceView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

@Schema(description = "One worker's EL (Earned Leave) day balance at one company.")
public record WorkerElBalanceResponse(UUID workerId, UUID companyId, BigDecimal elDaysAccrued, BigDecimal elDaysUsed, BigDecimal elDaysAvailable) {
    public static WorkerElBalanceResponse from(WorkerElBalanceView view) {
        return new WorkerElBalanceResponse(view.workerId(), view.companyId(), view.elDaysAccrued(), view.elDaysUsed(), view.elDaysAvailable());
    }
}
