package in.anytimework.atwbackend.payroll.domain;

/**
 * A {@link WorkerDeduction}'s maker-checker state. Purely internal to the payroll module (never crosses a
 * module boundary - unlike {@link DeductionType}, nothing outside this module needs to see this type, so it
 * carries no {@code @NamedInterface}).
 *
 * <p>{@link #NOT_REQUIRED} is the permanent, terminal state for FOOD/ACCOMMODATION/TRAVEL (the spec's own
 * "No worker consent step", and silence on any approval requirement for these three - they are usable the
 * moment they are created). Only {@link DeductionType#CUSTOM} ever starts at {@link #PENDING_APPROVAL} and
 * moves to {@link #APPROVED}/{@link #REJECTED} - see {@code chk_worker_deduction_custom_approval_only}
 * (V55) for the DB-level backstop of this rule.</p>
 */
public enum DeductionApprovalStatus {
    NOT_REQUIRED,
    PENDING_APPROVAL,
    APPROVED,
    REJECTED
}
