package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.YearMonth;

/**
 * What one automatic Salary release run did ({@link PayrollSalaryReleaseService#releaseDue}); the nightly job turns it
 * into its summary line.
 *
 * <p>The "skipped" run is built by {@link #skippedRun()}, not by a static {@code skipped()}: a record's component
 * {@code skipped} already declares the instance method {@code skipped()}, and Java allows only one method of that
 * name with no parameters.</p>
 *
 * @param skipped         {@code true} when nothing ran because no Billing day setting was in force on the night
 * @param releasedThrough the last month that was due ({@code null} when skipped)
 * @param monthsReleased  the company-months this run released: their earnings were closed now, or Pending credits
 *                        were found and released in them
 * @param creditsReleased how many Pending credits became Released, over every company-month
 * @param failed          the company-months that failed (each logged; tried again at the next run)
 */
public record SalaryReleaseRun(boolean skipped, YearMonth releasedThrough, int monthsReleased, int creditsReleased,
                               int failed) {

    /** The run of a night without a Billing day in force: nothing was looked at. */
    public static SalaryReleaseRun skippedRun() {
        return new SalaryReleaseRun(true, null, 0, 0, 0);
    }
}
