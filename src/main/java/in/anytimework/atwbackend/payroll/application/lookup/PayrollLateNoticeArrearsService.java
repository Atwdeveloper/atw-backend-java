package in.anytimework.atwbackend.payroll.application.lookup;

/**
 * The nightly catch-up of late-notice arrears (payroll redesign step 2a-3; plan §18 AS-22, AT-5, AT-10): when a Super
 * Admin saves a statutory change for a date that has already started (a late government notice), payroll posts the
 * rate difference for the credits already made as arrears corrections, right after the save commits. This step,
 * attendance's nightly job, runs it again for every notice still pending (a notice saved before 2a-3, or one whose
 * last pass had a failed day), as the night's last step so a long run never delays the Salary release.
 */
public interface PayrollLateNoticeArrearsService {

    /**
     * Nightly: runs a pass for every live late notice payroll hasn't finished with (never looked at, or PENDING), one
     * after the other; one failing notice doesn't stop the others. Each day of a notice posts in its own short
     * transaction; this method holds none.
     *
     * @return the step's summary, e.g. {@code 2 notice(s): 12 day(s) posted, 1 line(s) not automatic, 0 failed}, or
     *         {@code no late notice waiting}
     */
    String runPending();
}
