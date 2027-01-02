package in.anytimework.atwbackend.attendance.leave.application;

import java.math.BigDecimal;
import java.util.UUID;

/** One worker's EL balance at one company - {@code elDaysAvailable} is a computed convenience (accrued minus used), never stored separately. */
public record WorkerElBalanceView(UUID workerId, UUID companyId, BigDecimal elDaysAccrued, BigDecimal elDaysUsed, BigDecimal elDaysAvailable) {
}
