package in.anytimework.atwbackend.payroll.application;

/** Input to {@link PayComponentService#createComponent}. */
public record CreatePayComponentCommand(String code, String name, int displayOrder) {
}
