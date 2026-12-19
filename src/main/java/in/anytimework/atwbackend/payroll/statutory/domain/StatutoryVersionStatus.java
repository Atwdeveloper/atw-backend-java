package in.anytimework.atwbackend.payroll.statutory.domain;

/** Lifecycle of a statutory category version. Versions are never edited; only a future one can be cancelled. */
public enum StatutoryVersionStatus {
    /** Live: in force from its date (or scheduled, if the date is still ahead). */
    ACTIVE,
    /** A future change that was cancelled before its date. Kept for the audit trail, never applied. */
    CANCELLED
}
