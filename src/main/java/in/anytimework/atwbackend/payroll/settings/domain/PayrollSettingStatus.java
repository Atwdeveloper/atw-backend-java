package in.anytimework.atwbackend.payroll.settings.domain;

/** Lifecycle of one dated Payroll Setting row. Rows are never edited; only a future one can be cancelled. */
public enum PayrollSettingStatus {
    /** In force from its date (or scheduled, while the date is still ahead). */
    ACTIVE,
    /** A future change cancelled before its date. Kept for the history, never applied. */
    CANCELLED
}
