package in.anytimework.atwbackend.payroll.settings.domain;

/**
 * One allowed value of a {@link SettingType#CHOICE} setting.
 *
 * @param token what is stored and sent, e.g. {@code WITH_EACH_CREDIT}
 * @param label what the screen shows, e.g. {@code With each credit}
 */
public record SettingChoice(String token, String label) {
}
