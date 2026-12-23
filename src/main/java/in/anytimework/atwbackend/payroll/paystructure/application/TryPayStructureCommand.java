package in.anytimework.atwbackend.payroll.paystructure.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Try it's sample (design §8.4) exactly as the request sent it. Every field may be {@code null} on purpose: the
 * service fills the type's defaults, ignores the fields the type does not use, and answers 422 with a plain message
 * (and the field's name) for a value it can't use, instead of a generic 400.
 *
 * @param payRate                    required, 0 or more; on Piece Rate the rate per piece
 * @param units                      Piece Rate only: required, 0 or more
 * @param minimumDailyWage           required, 0 or more (a sample value, no master-data lookup)
 * @param hours                      Daily / Hourly / Piece Rate: above 0 and at most 24; default 8 (Daily, Piece Rate)
 *                                   or 1 (Hourly)
 * @param daysInMonth                28-31, default 30
 * @param workedShifts               Salary only: 0-31, default 26
 * @param workerAge                  0-120, default 30
 * @param esicEligible               default {@code true}
 * @param nightShift                 default {@code false}
 * @param employeePfAlreadyThisMonth 0 or more, default 0
 * @param companyValues              component id → the company's value; only the version's company choices, each
 *                                   within its limits; a {@code null} value means "use the default"
 * @param serviceFeePercent          0-100 with at most 4 decimals; default 8
 * @param asOf                       the date for the law and the settings; default today for a draft and
 *                                   max(today, its date) for an activated version
 */
public record TryPayStructureCommand(
        BigDecimal payRate,
        BigDecimal units,
        BigDecimal minimumDailyWage,
        BigDecimal hours,
        Integer daysInMonth,
        Integer workedShifts,
        Integer workerAge,
        Boolean esicEligible,
        Boolean nightShift,
        BigDecimal employeePfAlreadyThisMonth,
        Map<UUID, BigDecimal> companyValues,
        BigDecimal serviceFeePercent,
        LocalDate asOf) {

    public TryPayStructureCommand {
        // A copy that keeps null values (Map.copyOf would throw on them): null means "no choice".
        companyValues = companyValues == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(companyValues));
    }
}
