package in.anytimework.atwbackend.attendance.correction.application;

import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The texts an attendance correction writes, and the small helpers they share: the change summary (AS-61) with its
 * times of day in the clock's zone, the label of a waiting request (AS-49) and of a payroll credit type, a rupee
 * amount as payroll prints it, a date, a number or a missing value as the adjustment rows keep it, and a reason cut
 * to the length a request keeps.
 *
 * <p>Split out of {@link AttendanceCorrectionService} as a pure move (plan {@code docs/payroll-redesign-plan.md} §18
 * BC-10). Not a bean: the service builds it over the clock it already has. Only the change summary needs the clock
 * (its zone); the other helpers are static. It keeps no state between calls.</p>
 */
final class CorrectionTexts {

    /** The longest reason a request (and an overtime rejection it writes) keeps, as V84 and V78 store it. */
    static final int MAX_REASON = 500;
    /** A time of day in the change summary (AS-61), in the business zone: {@code 17:00}. */
    private static final DateTimeFormatter CLOCK_TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final String NONE = "none";

    private final Clock clock;

    CorrectionTexts(Clock clock) {
        this.clock = clock;
    }

    /**
     * AS-61: a short text of what changed, for payroll's header, the pay slip and the corrections list; times in the
     * business zone (IST). For example "Check-out 17:00 → 18:00; overtime 0 → 60 min", "Marked absent (was
     * 09:00–17:00)" or "Units 40 → 44".
     */
    String changeSummary(CorrectionFacts before, CorrectionFacts after) {
        boolean workedBefore = before.status() == AttendanceStatus.PRESENT;
        boolean workedAfter = after.status() == AttendanceStatus.PRESENT;
        List<String> parts = new ArrayList<>();
        if (workedBefore && workedAfter) {
            if (!Objects.equals(before.checkInAt(), after.checkInAt())) {
                parts.add("check-in " + clockTime(before.checkInAt()) + " → " + clockTime(after.checkInAt()));
            }
            if (!Objects.equals(before.checkOutAt(), after.checkOutAt())) {
                parts.add("check-out " + clockTime(before.checkOutAt()) + " → " + clockTime(after.checkOutAt()));
            }
        } else if (workedBefore) {
            parts.add((after.status() == AttendanceStatus.WEEK_OFF ? "marked as an unworked week-off" : "marked absent")
                    + " (was " + span(before) + ")");
        } else if (workedAfter) {
            parts.add("worked " + span(after) + " (was "
                    + (before.status() == AttendanceStatus.WEEK_OFF ? "an unworked week-off" : "absent") + ")");
        }
        if (workedAfter) {
            BigDecimal unitsBefore = workedBefore ? before.units() : null;
            if (after.units() != null && !sameNumber(unitsBefore, after.units())) {
                parts.add(unitsBefore == null ? "units " + numberText(after.units())
                        : "units " + numberText(unitsBefore) + " → " + numberText(after.units()));
            }
            int overtimeBefore = workedBefore ? orZero(before.overtimeMinutes()) : 0;
            int overtimeAfter = orZero(after.overtimeMinutes());
            if (overtimeBefore != overtimeAfter) {
                parts.add(workedBefore ? "overtime " + overtimeBefore + " → " + overtimeAfter + " min"
                        : "overtime " + overtimeAfter + " min");
            }
        }
        if (parts.isEmpty()) {
            return "Facts unchanged";
        }
        String text = String.join("; ", parts);
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /** AS-49's label of a waiting request, with its article: "an overtime", "a week-off work"... */
    static String requestLabel(ApprovalSubject subject) {
        return switch (subject) {
            case MANUAL_ENTRY -> "a manual entry";
            case FORGOTTEN_CHECKOUT -> "a forgotten check-out";
            case LATE_ARRIVAL -> "a late arrival";
            case NORMAL_DAY -> "a normal day";
            case OVERTIME -> "an overtime";
            case WEEK_OFF_WORK -> "a week-off work";
            case UNITS -> "a units";
            case CORRECTION -> "a correction";
        };
    }

    /** A payroll credit type in words, as payroll names them in its own texts. */
    static String creditTypeLabel(String creditType) {
        return switch (creditType) {
            case "DAY" -> "day";
            case "SALARY_DAY" -> "Salary day";
            case "OVERTIME" -> "overtime";
            case "WEEK_OFF_WORK" -> "week-off work";
            case "FESTIVAL_WORK" -> "festival work";
            case "CORRECTION" -> "correction";
            default -> creditType.toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    /**
     * A rupee amount as payroll prints it ({@code PayText.inr}, which attendance may not import: plan §8 module rule):
     * 2 decimals rounded HALF_UP, grouped in lakhs, a negative amount with U+2212, e.g. {@code −₹12,34,567.89}.
     */
    static String inr(BigDecimal amount) {
        BigDecimal rounded = amount.setScale(2, RoundingMode.HALF_UP);
        String plain = rounded.abs().toPlainString();
        int point = plain.indexOf('.');
        String whole = plain.substring(0, point);
        int lastThree = Math.max(0, whole.length() - 3);
        String rest = whole.substring(0, lastThree);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < rest.length(); i++) {
            if (i > 0 && (rest.length() - i) % 2 == 0) {
                text.append(',');
            }
            text.append(rest.charAt(i));
        }
        if (!rest.isEmpty()) {
            text.append(',');
        }
        text.append(whole, lastThree, whole.length()).append(plain, point, plain.length());
        return (rounded.signum() < 0 ? "−" : "") + "₹" + text;
    }

    static String dateText(LocalDate date) {
        return AttendanceService.DATE.format(date);
    }

    private String clockTime(Instant instant) {
        return instant == null ? NONE : CLOCK_TIME.format(instant.atZone(clock.getZone()));
    }

    private String span(CorrectionFacts worked) {
        return clockTime(worked.checkInAt()) + "–" + clockTime(worked.checkOutAt());
    }

    static int orZero(Integer value) {
        return value == null ? 0 : value;
    }

    static boolean sameNumber(BigDecimal first, BigDecimal second) {
        return first == null ? second == null : second != null && first.compareTo(second) == 0;
    }

    static String numberText(BigDecimal value) {
        return value == null ? NONE : value.stripTrailingZeros().toPlainString();
    }

    static String text(Object value) {
        return value == null ? NONE : value.toString();
    }

    static String cut(String text) {
        return text.length() <= MAX_REASON ? text : text.substring(0, MAX_REASON - 1) + "…";
    }
}
