package in.anytimework.atwbackend.payroll.settings.domain;

/** The groups the Payroll Settings screen shows, in screen order (plan §4.4). */
public enum SettingGroup {
    MONTH_AND_TIME("Month & time"),
    LEGAL_LIMITS("Legal limits"),
    DEDUCTIONS("Deductions"),
    PIECE_RATE("Piece rate"),
    CANCELLATION("Cancellation"),
    FUNDS("Funds"),
    ALERTS("Alerts"),
    ATTENDANCE_AND_VACANCY("Attendance & vacancy"),
    BILLING("Billing"),
    /** The two percentages only today's engine reads; they go with it in step 1f. */
    OLD_ENGINE("Today's engine (until step 1f)");

    private final String label;

    SettingGroup(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
