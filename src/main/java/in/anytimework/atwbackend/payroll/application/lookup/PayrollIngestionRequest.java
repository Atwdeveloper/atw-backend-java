package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Objects;
import java.util.UUID;

/**
 * One employed day of one assignment, as attendance hands it to {@link PayrollCreditIngestionService#ingestDay}
 * (plan §8.2 flow 3). Built by the attendance module (the crediting of a day that became final, and the payroll sweep
 * {@code attendance.application.PayrollCreditSweepService}), the one place that may read both the vacancy and the
 * attendance modules; payroll never depends on either (they depend on payroll), so this record uses only payroll's
 * own and plain Java types.
 *
 * <p>Attendance sends a day once it is final: checked out, nothing that holds the whole day still waiting for a
 * decision, Piece Rate units decided. Payroll trusts that and decides the rest (which credits, the pay rules in force,
 * the money). A day's overtime and week-off work have decisions of their own (plan §18 AJ-16, AL-3): while one is
 * still waiting, the day is sent without it (no overtime minutes, {@link Day#weekOffWorkPayable} false), and sent again
 * once it is decided. Payroll then makes only the credits the day doesn't have yet and never works out the day's own
 * credit again (spec §3.3).</p>
 *
 * <p>The same record carries a day's corrected facts to {@link PayrollCorrectionService} (plan §18 AS, step 2a): the
 * day as it should have been, which may be an absence ({@link DayKind#ABSENT}) that reverses the day's credits.</p>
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
     * The vacancy's shift (plan §18 AJ-7: one shift for all the vacancy's days). Its paid minutes are the one formula
     * the publish quote, the trial fit check, the credits and the trial clock all use, and {@link #checkOutWindow} is
     * the one rule for how long after its end a shift still takes its check-out (AO-Q1, AO-Q2).
     *
     * @param lunchMinutes the lunch break in minutes (0 for none)
     */
    public record Shift(LocalTime start, LocalTime end, int lunchMinutes, boolean lunchPaid) {

        private static final int MINUTES_PER_DAY = 24 * 60;

        public Shift {
            Objects.requireNonNull(start, "start");
            Objects.requireNonNull(end, "end");
            if (lunchMinutes < 0) {
                throw new IllegalArgumentException("lunchMinutes must not be negative");
            }
        }

        /** Start to end in whole minutes, AJ-8's "shift minutes": an end at or before the start is the next day. */
        public long spanMinutes() {
            long minutes = Duration.between(start, end).toMinutes();
            return minutes <= 0 ? minutes + MINUTES_PER_DAY : minutes;
        }

        /**
         * The paid minutes of one full shift (AJ-7): {@link #spanMinutes} less the lunch break when it is unpaid. 0 or
         * less for a nonsense shift (a lunch as long as the shift); the callers refuse that.
         */
        public long paidMinutes() {
            return lunchPaid ? spanMinutes() : spanMinutes() - lunchMinutes;
        }

        /**
         * The share of the shift a day pays (plan §18 AJ-8): the minutes present inside the shift ÷ {@link #spanMinutes},
         * never more than 1. The lunch sits inside the span, so an unpaid lunch comes off in proportion. <em>Example:</em>
         * 9:00 to 18:00 with a 1-hour unpaid lunch, present 13:00 to 18:00 = 300 ÷ 540 = 5/9 of the day's pay.
         *
         * @param minutesInShift the minutes present inside the shift (attendance works them out: a check-in within the
         *                       grace counts from the shift start, nothing after the shift end counts)
         */
        public BigDecimal share(long minutesInShift) {
            if (minutesInShift < 0) {
                throw new IllegalArgumentException("minutesInShift must not be negative, not " + minutesInShift);
            }
            long span = spanMinutes();
            return minutesInShift >= span ? BigDecimal.ONE
                    : BigDecimal.valueOf(minutesInShift).divide(BigDecimal.valueOf(span), PayCalculator.MC);
        }

        /**
         * How long after its end a shift still takes its check-out (plan §18 AL-10, AO-Q1): the forgotten check-out
         * cut-off, or less when the next date's check-in opens sooner, and never less than 0 (a day never stops taking
         * its check-out before its own shift ends). The next shift starts 24 hours after this one starts, so its
         * check-in opens 24 h less this shift's span less the earliest check-in hours after this shift ends.
         *
         * <p>The ONE closing-time formula: attendance stops taking day D's check-out at its shift end plus this window
         * (AO-Q1), and vacancy publish refuses overtime whose "starts after" hours don't fit inside it (AO-Q2), so the
         * two can never disagree. Exact to the second; the lunch plays no part. Every day is 24 hours: the app's zone
         * (Asia/Kolkata) has no daylight saving.</p>
         *
         * <p><em>Example:</em> 06:00 to 02:30 (a span of 20 h 30 min) with a 4-hour cut-off and a 2-hour earliest
         * check-in: the next shift's check-in opens at 04:00, so the window is min(4 h, 24 h - 20 h 30 min - 2 h) =
         * 1 h 30 min. A 09:00 to 18:00 shift has the whole 4 hours.</p>
         *
         * @param start                       the shift start
         * @param end                         the shift end: the next day when at or before {@code start}, so an end
         *                                    equal to the start is a 24-hour shift
         * @param cutOffHours                 the forgotten check-out cut-off in force on the shift's date
         * @param nextDayEarliestCheckInHours the earliest check-in in force on the next date (its shift's check-in)
         * @throws IllegalArgumentException when either number of hours is negative
         */
        public static Duration checkOutWindow(LocalTime start, LocalTime end, int cutOffHours,
                                              int nextDayEarliestCheckInHours) {
            Objects.requireNonNull(start, "start");
            Objects.requireNonNull(end, "end");
            if (cutOffHours < 0 || nextDayEarliestCheckInHours < 0) {
                throw new IllegalArgumentException("Hours must not be negative, not a cut-off of " + cutOffHours
                        + " and an earliest check-in of " + nextDayEarliestCheckInHours);
            }
            Duration span = Duration.between(start, end);
            if (!span.isPositive()) {
                span = span.plusDays(1);
            }
            Duration untilNextCheckIn = Duration.ofDays(1).minus(span).minusHours(nextDayEarliestCheckInHours);
            Duration cutOff = Duration.ofHours(cutOffHours);
            Duration window = untilNextCheckIn.compareTo(cutOff) < 0 ? untilNextCheckIn : cutOff;
            return window.isNegative() ? Duration.ZERO : window;
        }

        /**
         * Whether overtime that starts {@code startsAfterHours} after the shift end can ever be recorded, when the
         * shift takes its check-out for {@code window} after its end ({@link #checkOutWindow}): only when it starts
         * strictly inside the window, because attendance counts whole minutes (plan §18 AO-Q2). Vacancy publish refuses
         * overtime this says no to, and a Payroll Settings change that would turn a published vacancy's yes into a no is
         * warned about (payroll redesign step 1h-4).
         */
        public static boolean overtimeReachable(int startsAfterHours, Duration window) {
            return Duration.ofHours(startsAfterHours).compareTo(Objects.requireNonNull(window, "window")) < 0;
        }

        /** A check-out window in words: {@code 4 h}, {@code 1 h 30 min}, {@code 45 min}, {@code 0 min}. */
        public static String windowText(Duration window) {
            long hours = window.toHours();
            int minutes = window.toMinutesPart();
            return hours == 0 ? minutes + " min" : minutes == 0 ? hours + " h" : hours + " h " + minutes + " min";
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
     * @param kind              a worked day, a Salary week-off the worker didn't work (paid, plan §5 Salary month), or
     *                          an absence that pays nothing (only a correction sends one, {@link DayKind#ABSENT})
     * @param weekOff           whether the date is one of the vacancy's week-off days
     * @param attendanceId      the attendance row: a worked day's; for a paid day off, empty when the date has no row,
     *                          or the row of a manual entry on that week-off that was rejected (its status is
     *                          {@code WEEK_OFF}, plan §18 AP-3); for an absence, the row if the date still has one
     *                          (optional)
     * @param checkInAt         worked days only
     * @param checkOutAt        worked days only
     * @param overtimeMinutes   approved overtime minutes (empty or 0 for none, and while the overtime still waits for
     *                          its decision); always empty for an absence
     * @param unitsCompleted    Piece Rate: the approved units for the day (0 when they were rejected); always empty for
     *                          an absence
     * @param minutesInShift    worked days only: the minutes present inside the shift (0 or more), which decide the
     *                          day's {@link Shift#share share} (plan §18 AJ-8). Empty for a paid day off (a whole day)
     *                          and for an absence
     * @param weekOffWorkPayable whether to make the day's Week-off Work credit now (plan §18 AJ-14, AL-3): true for a
     *                          worked week-off whose week-off decision was approved, or that needs none (the company's
     *                          week-off mode is Auto); false while that decision waits (the day is sent again once it
     *                          is decided) or when it was rejected (the day's hours are still paid, the Week-off Work
     *                          credit isn't), and always false for any other day
     * @param festivalId        the company festival that covers the vacancy on this date (step 2f, plan §18 AY), or
     *                          {@code null}. A festival is a day off like a week-off: a Salary worker is paid the day
     *                          whether or not they come (a {@link DayKind#PAID_DAY_OFF paid day off} when they don't);
     *                          any other worker who skips it has an unpaid day off, which is never sent. Payroll checks
     *                          that it is still the date's festival for the vacancy and pays its multiplier
     * @param festivalWorkPayable whether to make the day's Festival Work credit now (AY-8): true for a worked festival
     *                          unless a week-off decision on the same day still waits (the day is sent again once it is
     *                          decided); always false for any other day. When the day's Week-off Work is payable too,
     *                          payroll pays the higher of the two, never both
     */
    public record Day(LocalDate date, DayKind kind, boolean weekOff, UUID attendanceId, Instant checkInAt,
                      Instant checkOutAt, Integer overtimeMinutes, BigDecimal unitsCompleted, Integer minutesInShift,
                      boolean weekOffWorkPayable, UUID festivalId, boolean festivalWorkPayable) {

        /** A day that is no festival (every day before step 2f). */
        public Day(LocalDate date, DayKind kind, boolean weekOff, UUID attendanceId, Instant checkInAt,
                   Instant checkOutAt, Integer overtimeMinutes, BigDecimal unitsCompleted, Integer minutesInShift,
                   boolean weekOffWorkPayable) {
            this(date, kind, weekOff, attendanceId, checkInAt, checkOutAt, overtimeMinutes, unitsCompleted,
                    minutesInShift, weekOffWorkPayable, null, false);
        }

        public Day {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(kind, "kind");
            if (kind == DayKind.WORKED && (attendanceId == null || checkInAt == null || checkOutAt == null)) {
                throw new IllegalArgumentException("A worked day needs its attendance row, check-in and check-out");
            }
            if (kind == DayKind.WORKED && (minutesInShift == null || minutesInShift < 0)) {
                throw new IllegalArgumentException("A worked day needs its minutes inside the shift (0 or more)");
            }
            if (weekOffWorkPayable && (kind != DayKind.WORKED || !weekOff)) {
                throw new IllegalArgumentException("Only a worked week-off can have Week-off Work pay");
            }
            if (festivalWorkPayable && (kind != DayKind.WORKED || festivalId == null)) {
                throw new IllegalArgumentException("Only a worked festival can have Festival Work pay");
            }
            if (kind == DayKind.PAID_DAY_OFF && !weekOff && festivalId == null) {
                throw new IllegalArgumentException("A paid day off is a week-off or a festival");
            }
            // An absence pays nothing, so it carries nothing that could be paid: a time, minutes, overtime or units
            // would contradict it (and a correction that reverses the day must not quietly keep one of them).
            if (kind == DayKind.ABSENT && (checkInAt != null || checkOutAt != null || minutesInShift != null
                    || overtimeMinutes != null || unitsCompleted != null)) {
                throw new IllegalArgumentException("An absent day has no check-in, check-out, minutes inside the shift,"
                        + " overtime or units");
            }
        }

        /** A Salary week-off with no attendance row. */
        public static Day paidDayOff(LocalDate date) {
            return paidDayOff(date, null);
        }

        /**
         * A day the worker didn't come, which pays nothing (plan §18 AS, step 2a). Only a correction sends one: an
         * approved attendance change that turns a credited day into an absence, so the day's credits are reversed.
         * Normal crediting never sends it ({@code ingestDay} makes nothing for it). A Salary week-off is never absent:
         * it is paid whether or not the worker came (AI-3), so its corrected facts are a
         * {@link #paidDayOff(LocalDate, UUID) paid day off}.
         *
         * @param weekOff      whether the date is one of the vacancy's week-off days
         * @param attendanceId the attendance row if the date still has one, else {@code null}
         */
        public static Day absent(LocalDate date, boolean weekOff, UUID attendanceId) {
            return absent(date, weekOff, null, attendanceId);
        }

        /**
         * {@link #absent(LocalDate, boolean, UUID)} on a date that may be a festival (step 2f): a Salary festival is
         * never absent either, so payroll refuses it.
         *
         * @param festivalId the date's festival for the vacancy, or {@code null}
         */
        public static Day absent(LocalDate date, boolean weekOff, UUID festivalId, UUID attendanceId) {
            return new Day(date, DayKind.ABSENT, weekOff, attendanceId, null, null, null, null, null, false, festivalId,
                    false);
        }

        /**
         * A Salary week-off the worker didn't work, with its attendance row if it has one: a manual entry on the
         * week-off that was rejected leaves a row that wasn't worked (status {@code WEEK_OFF}), which pays like a
         * week-off with no row (plan §18 AP-3). The credit keeps the row.
         *
         * @param attendanceId the row, or {@code null} for a date with none (the same as
         *                     {@link #paidDayOff(LocalDate)})
         */
        public static Day paidDayOff(LocalDate date, UUID attendanceId) {
            return paidDayOff(date, attendanceId, true, null);
        }

        /**
         * A Salary day off the worker didn't work: a week-off, a festival (step 2f, plan §18 AY-5), or both.
         *
         * @param attendanceId the day's row (a rejected manual entry), or {@code null} for a date with none
         * @param festivalId   the date's festival for the vacancy, or {@code null} for a plain week-off
         * @throws IllegalArgumentException when it is neither a week-off nor a festival
         */
        public static Day paidDayOff(LocalDate date, UUID attendanceId, boolean weekOff, UUID festivalId) {
            return new Day(date, DayKind.PAID_DAY_OFF, weekOff, attendanceId, null, null, null, null, null, false,
                    festivalId, false);
        }

        /** Whether the date is a company festival for the vacancy (step 2f). */
        public boolean festival() {
            return festivalId != null;
        }

        /**
         * Whether the date is a day off for the vacancy, a week-off or a festival (step 2f): a Salary worker is paid it
         * whole whether or not they come (AI-3, AY-5).
         */
        public boolean dayOff() {
            return weekOff || festivalId != null;
        }

        /**
         * Whether the worker was present for at least one minute of the shift; a paid day off is a whole day and an
         * absence has none.
         */
        public boolean anyTimeInShift() {
            return switch (kind) {
                case WORKED -> minutesInShift > 0;
                case PAID_DAY_OFF -> true;
                case ABSENT -> false;
            };
        }
    }

    /** What kind of employed day it is. */
    public enum DayKind {
        /** The worker came (an approved, checked-out attendance row). */
        WORKED,
        /**
         * A Salary week-off the worker didn't work (no row, or a rejected manual entry's row): still paid, so the month
         * pays the whole salary.
         */
        PAID_DAY_OFF,
        /**
         * The worker didn't come, and the day pays nothing (plan §18 AS, step 2a). Only a correction sends it: an
         * approved attendance change turned a credited day into an absence, so the day's credits are reversed. Normal
         * crediting never sends it, and {@code ingestDay} makes nothing for it.
         */
        ABSENT
    }
}
