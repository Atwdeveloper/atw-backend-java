package in.anytimework.atwbackend.payroll.settings.domain;

import java.math.BigDecimal;

/**
 * One Cancellation Compensation window (plan §4.4, §6.6): "within X h" means X hours or less before the first
 * removed day's shift start.
 *
 * @param withinHours {@code null} for the first window (no applicant, or more than the next window's hours)
 * @param percent     the % of each booked worker's one-day wage, 0-100
 */
public record CancellationWindow(BigDecimal withinHours, BigDecimal percent) {
}
