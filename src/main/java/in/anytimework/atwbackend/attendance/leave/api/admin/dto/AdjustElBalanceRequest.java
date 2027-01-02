package in.anytimework.atwbackend.attendance.leave.api.admin.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

/** Sets a worker's accrued EL balance at a company DIRECTLY - an interim admin stand-in, not the real accrual engine (see {@code WorkerElBalanceService}'s own Javadoc). */
public record AdjustElBalanceRequest(
        @NotNull UUID workerId,
        @NotNull UUID companyId,
        @NotNull @DecimalMin("0") BigDecimal elDaysAccrued
) {
}
