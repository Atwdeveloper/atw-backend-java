package in.anytimework.atwbackend.payroll.domain;

/**
 * A {@link WorkerDeduction}'s maker-checker state. Purely internal to the payroll module (never crosses a
 * module boundary, so it carries no {@code @NamedInterface}).
 *
 * <p>{@link #NOT_REQUIRED} is the permanent, terminal state for a deduction whose type needed no approval when it
 * was made (seeded: Food, Accommodation, Travel - the spec's own "No worker consent step", and silence on any
 * approval requirement for these three). Only a deduction whose type needed approval at that moment (seeded: Custom)
 * ever starts at {@link #PENDING_APPROVAL} and moves to {@link #APPROVED}/{@link #REJECTED}. The status is fixed when
 * the deduction is created (step 1c decision U1); since V71 the rule lives in {@code WorkerDeduction}'s constructor
 * and {@code DeductionService.decide}, not in a CHECK (the type's flag lives in another table).</p>
 */
public enum DeductionApprovalStatus {
    NOT_REQUIRED,
    PENDING_APPROVAL,
    APPROVED,
    REJECTED
}
