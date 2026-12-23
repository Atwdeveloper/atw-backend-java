package in.anytimework.atwbackend.payroll.paystructure.application;

/**
 * The two Payroll Settings that decide how long after its end a shift still takes its check-out (plan §18 AL-10,
 * AO-Q1), as of the date a vacancy is quoted, for the publish check on overtime's "starts after" hours (AO-Q2). The
 * settings reader fills them; the quote turns them into the window with
 * {@code PayrollIngestionRequest.Shift.checkOutWindow}, the formula attendance closes a day with.
 *
 * <p>Each value may be {@code null}, meaning "no value on that date": the quote then shows a {@code No value for …}
 * block instead of throwing, as for {@link LegalLimits}.</p>
 *
 * @param cutOffHours          "Forgotten check-out cut-off": whole hours after the shift end, e.g. 4
 * @param earliestCheckInHours "Earliest check-in": whole hours before a shift starts that its check-in opens, e.g. 2
 */
public record CheckOutLimits(Integer cutOffHours, Integer earliestCheckInHours) {

    /** Both missing; also what a vacancy without overtime is quoted with, so neither setting is read for it. */
    public static CheckOutLimits none() {
        return new CheckOutLimits(null, null);
    }
}
