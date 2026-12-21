package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Objects;
import java.util.UUID;

/**
 * One employed day of one assignment, as the payroll sweep hands it to
 * {@link PayrollCreditIngestionService#ingestDay} (plan §8.2 flow 3). Built by the attendance module's sweep
 * ({@code attendance.application.PayrollCreditSweepService}), the one place that may read both the vacancy and the
 * attendance modules; payroll never depends on either (they depend on payroll), so this record uses only payroll's
 * own and plain Java types.
 *
 * <p>The sweep sends a day only once it is final: attendance approved, checked out, Piece Rate units approved. Payroll
 * trusts that and decides the rest (which credits, the pay rules in force, the money).</p>
 *
 * @param vacancyId        the vacancy: the key of its locked pay terms ({@code vacancy_pay_structure})
 * @param designationId    decides the minimum wage (skill category) and the statutory switches
 * @param companyAddressId the work site: its state decides the minimum wage
 * @param payRate          the vacancy's pay rate (per month, day, hour or unit, by type)
 * @param overtimeAllowed  whether the vacancy allows overtime; without it, overtime minutes are not paid
 */
public record PayrollIngestionRequest(UUID vacancyApplicationId, UUID vacancyId, UUID workerId, UUID companyId,
                                      UUID designationId, UUID companyAddressId, PayStructureType vacancyType,
                                      BigDecimal payRate, Shift shift, boolean overtimeAllowed, Trial trial, Day day) {

    public PayrollIngestionRequest {
        Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(designationId, "designationId");
        Objects.requireNonNull(companyAddressId, "companyAddressId");
        Objects.requireNonNull(vacancyType, "vacancyType");
        Objects.requireNonNull(payRate, "payRate");
        Objects.requireNonNull(shift, "shift");
        Objects.requireNonNull(trial, "trial");
        Objects.requireNonNull(day, "day");
    }

    /**
     * The vacancy's shift. Paid hours = the shift less the lunch break when lunch is unpaid (spec §7.9: no half-day).
     *
     * @param lunchMinutes the lunch break in minutes (0 for none)
     */
    public record Shift(LocalTime start, LocalTime end, int lunchMinutes, boolean lunchPaid) {

        public Shift {
            Objects.requireNonNull(start, "start");
            Objects.requireNonNull(end, "end");
            if (lunchMinutes < 0) {
                throw new IllegalArgumentException("lunchMinutes must not be negative");
            }
        }
    }

    /**
     * The trial on this day.
     *
     * @param inTrialWindow whether the day falls in the vacancy's trial window (a label on the credit)
     * @param paid          whether the vacancy pays the trial whatever its outcome
     * @param passed        whether the worker has passed the trial by now (worked time over the trial length)
     */
    public record Trial(boolean inTrialWindow, boolean paid, boolean passed) {

        /** A vacancy without a trial. */
        public static final Trial NONE = new Trial(false, true, true);

        /** An unpaid trial whose outcome is not known yet: the day's credits are saved HELD (spec §5.5). */
        public boolean holdCredits() {
            return !paid && !passed;
        }
    }

    /**
     * The day itself.
     *
     * @param kind            a worked day, or a Salary week-off with no attendance (paid, plan §5 Salary month)
     * @param weekOff         whether the date is one of the vacancy's week-off days
     * @param attendanceId    the attendance row (empty for a paid day off)
     * @param checkInAt       worked days only
     * @param checkOutAt      worked days only
     * @param overtimeMinutes approved overtime minutes (empty or 0 for none)
     * @param unitsCompleted  Piece Rate: the approved units for the day
     */
    public record Day(LocalDate date, DayKind kind, boolean weekOff, UUID attendanceId, Instant checkInAt,
                      Instant checkOutAt, Integer overtimeMinutes, BigDecimal unitsCompleted) {

        public Day {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(kind, "kind");
            if (kind == DayKind.WORKED && (attendanceId == null || checkInAt == null || checkOutAt == null)) {
                throw new IllegalArgumentException("A worked day needs its attendance row, check-in and check-out");
            }
        }

        /** A Salary week-off with no attendance row. */
        public static Day paidDayOff(LocalDate date) {
            return new Day(date, DayKind.PAID_DAY_OFF, true, null, null, null, null, null);
        }
    }

    /** What kind of employed day it is. */
    public enum DayKind {
        /** The worker came (an approved, checked-out attendance row). */
        WORKED,
        /** A Salary week-off the worker didn't work: still paid, so the month pays the whole salary. */
        PAID_DAY_OFF
    }
}
