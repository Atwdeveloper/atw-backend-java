package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * Whether a {@link VacancyPayChange} still applies (payroll redesign step 2e, table {@code vacancy_pay_change}, V89).
 *
 * <p><b>Stored contract.</b> The names are saved in {@code vacancy_pay_change.status} (its CHECKs name them): never
 * rename a value without migrating the rows.</p>
 */
public enum VacancyPayChangeStatus {

    /** Saved: its periods start on its date. */
    SAVED,

    /**
     * Cancelled by a Super Admin before its date, with a reason: its periods were deleted (never used for pay) and the
     * row stays as the record of who cancelled it, when and why. Final.
     */
    CANCELLED
}
