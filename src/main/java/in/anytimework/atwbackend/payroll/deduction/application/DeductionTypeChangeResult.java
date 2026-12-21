package in.anytimework.atwbackend.payroll.deduction.application;

/** The type after an add, edit or status change, with the toast. */
public record DeductionTypeChangeResult(DeductionTypeView deductionType, String message) {
}
