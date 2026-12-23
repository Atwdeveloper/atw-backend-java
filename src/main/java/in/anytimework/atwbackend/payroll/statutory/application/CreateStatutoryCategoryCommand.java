package in.anytimework.atwbackend.payroll.statutory.application;

/** A new statutory category with its first version and rows (plan §4.2 "New category"). */
public record CreateStatutoryCategoryCommand(String code, String name, StatutoryProposal firstVersion) {
}
