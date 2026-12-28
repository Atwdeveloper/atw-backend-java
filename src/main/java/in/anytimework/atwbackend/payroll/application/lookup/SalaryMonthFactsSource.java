package in.anytimework.atwbackend.payroll.application.lookup;

/**
 * Reads a Salary month's attendance facts for its month-end adjustment
 * ({@link PayrollCreditIngestionService#postMonthEndAdjustment}). Payroll calls it once, after it has taken the
 * assignment's payroll lock and inside the caller's transaction, so the facts are read after every earlier writer of
 * the assignment has committed: a correction or an EL draw that committed a moment ago is seen, and the difference it
 * makes is posted once.
 */
@FunctionalInterface
public interface SalaryMonthFactsSource {

    /** The month's facts, read now. */
    SalaryMonthFacts read();
}
