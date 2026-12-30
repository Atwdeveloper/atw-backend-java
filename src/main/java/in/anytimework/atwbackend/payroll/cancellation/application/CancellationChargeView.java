package in.anytimework.atwbackend.payroll.cancellation.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One Cancellation Compensation as the admin screens read it (step 2h). The list leaves {@code shares} empty and
 * {@code workersCharged} at -1 (not counted there); the detail fills both.
 *
 * @param status AWAITING_PAYMENT, NO_CHARGE or VOIDED
 */
public record CancellationChargeView(
        UUID id,
        UUID companyId,
        String companyName,
        UUID vacancyId,
        String vacancyCode,
        String vacancyType,
        String action,
        LocalDate oldEndDate,
        LocalDate lastKeptDay,
        LocalDate firstRemovedDay,
        Instant shiftStartsAt,
        BigDecimal hoursBefore,
        BigDecimal windowPercent,
        BigDecimal payRate,
        BigDecimal oneDayWage,
        int workersBooked,
        int workersOnLeave,
        int workersCharged,
        BigDecimal total,
        String status,
        String requestedBy,
        UUID confirmedByAdminId,
        String confirmedBy,
        Instant confirmedAt,
        String voidReason,
        UUID voidedByAdminId,
        String voidedBy,
        Instant voidedAt,
        List<Share> shares
) {

    /** One worker's share. */
    public record Share(UUID vacancyApplicationId, UUID workerId, String workerCode, String workerName,
                        BigDecimal amount) {
    }

    /** One company's charges awaiting payment. */
    public record CompanyAwaiting(UUID companyId, String companyName, long charges, BigDecimal total) {
    }
}
