package in.anytimework.atwbackend.partner.application;

/**
 * Where one rule assignment stands TODAY - computed on read, never stored (it changes by itself as dates pass).
 *
 * <ul>
 *   <li>{@link #CURRENT} - the assignment in effect today (exactly one per partner).</li>
 *   <li>{@link #UPCOMING} - starts after today; can still be cancelled.</li>
 *   <li>{@link #PAST} - started on or before today but a later one has replaced it.</li>
 *   <li>{@link #CANCELLED} - cancelled before it started; never counted.</li>
 * </ul>
 */
public enum PartnerRuleAssignmentState {
    CURRENT,
    UPCOMING,
    PAST,
    CANCELLED
}
