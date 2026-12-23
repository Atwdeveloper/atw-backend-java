package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What a vacancy's pay depends on, as the vacancy form holds it (plan §4.5, §8.2 flow 4). Payroll works out the rest
 * itself: the Pay Structure version, the minimum wage for the address's state and the designation's skill category,
 * the designation's statutory switches, the settings and the law, the payable hours and whether it is a night shift.
 *
 * @param overtimeAllowed      the vacancy's "overtime allowed" switch; without it the quote shows no overtime
 * @param payValues            the company's picks; a component without a pick gets the Pay Structure's default
 * @param expectedWorkedShifts Salary only: the shifts expected in a month, used only by per-shift Extra Pay;
 *                             {@code null} = 26
 * @param expectedUnits        Piece Rate only: the pieces made in the quoted shift; {@code null} = 1
 */
public record VacancyPayFacts(
        PayStructureType vacancyType,
        UUID companyId,
        UUID companyAddressId,
        UUID designationId,
        BigDecimal payRate,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        int lunchDurationMinutes,
        boolean lunchPaid,
        Set<DayOfWeek> weekOffDays,
        boolean overtimeAllowed,
        List<VacancyPayValue> payValues,
        Integer expectedWorkedShifts,
        BigDecimal expectedUnits) {

    public VacancyPayFacts {
        Objects.requireNonNull(vacancyType, "vacancyType");
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(companyAddressId, "companyAddressId");
        Objects.requireNonNull(designationId, "designationId");
        Objects.requireNonNull(payRate, "payRate");
        Objects.requireNonNull(shiftStartTime, "shiftStartTime");
        Objects.requireNonNull(shiftEndTime, "shiftEndTime");
        weekOffDays = weekOffDays == null ? Set.of() : Set.copyOf(weekOffDays);
        payValues = payValues == null ? List.of() : List.copyOf(payValues);
    }
}
