package in.anytimework.atwbackend.payroll.deduction.application;

import java.util.UUID;

/** An Active deduction type a new worker deduction may use, with what the deduction needs from it. */
public record UsableDeductionType(UUID id, String name, boolean needsApproval) {
}
