package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The facts a Cancellation Compensation is worked out from (step 2h), as the vacancy module sees them.
 *
 * @param paidMinutesPerShift  the planned shift's paid minutes (Hourly's one-day wage)
 * @param firstRemovedDay      the first removed working day (week-offs skipped); {@code null} when none is removed
 * @param shiftStartsAt        that day's shift start; {@code null} with it
 * @param now                  the moment the hours left are counted from
 * @param booked               the workers booked on {@code firstRemovedDay}, those on approved leave left out
 * @param workersOnLeave       how many booked workers were left out for approved leave that day
 * @param earliestCheckInHours the "Earliest check-in" setting the last kept day was worked out with (kept in the
 *                             record's settings snapshot)
 */
public record CancellationQuoteRequest(
        UUID companyId,
        UUID vacancyId,
        PayStructureType vacancyType,
        BigDecimal payRate,
        long paidMinutesPerShift,
        LocalDate firstRemovedDay,
        Instant shiftStartsAt,
        Instant now,
        List<BookedWorker> booked,
        int workersOnLeave,
        BigDecimal earliestCheckInHours
) {

    public CancellationQuoteRequest {
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(vacancyType, "vacancyType");
        Objects.requireNonNull(payRate, "payRate");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(earliestCheckInHours, "earliestCheckInHours");
        if ((firstRemovedDay == null) != (shiftStartsAt == null)) {
            throw new IllegalArgumentException("firstRemovedDay and shiftStartsAt go together");
        }
        booked = booked == null ? List.of() : List.copyOf(booked);
    }

    /** One worker booked on the first removed day. */
    public record BookedWorker(UUID vacancyApplicationId, UUID workerId) {

        public BookedWorker {
            Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
            Objects.requireNonNull(workerId, "workerId");
        }
    }
}
