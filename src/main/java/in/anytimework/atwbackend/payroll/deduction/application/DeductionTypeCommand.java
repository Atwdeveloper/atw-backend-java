package in.anytimework.atwbackend.payroll.deduction.application;

/**
 * Add or edit a deduction type. {@code payslipName} blank = the name (mockup). {@code needsApproval} is required.
 */
public record DeductionTypeCommand(String name, String payslipName, Boolean needsApproval) {
}
