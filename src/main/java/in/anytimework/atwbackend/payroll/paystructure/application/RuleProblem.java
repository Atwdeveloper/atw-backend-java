package in.anytimework.atwbackend.payroll.paystructure.application;

import java.util.Objects;
import java.util.UUID;

/**
 * One problem the Pay Structure rule checker found (design D25). Every rule in {@link PayStructureRules} reports
 * through this one record, so Save (422), validate (200 + problems), Copy, the version detail and Activate all show
 * the same texts.
 *
 * <p>Why a {@code code} and not just a message: the API keeps the code stable when the wording changes, the
 * frontend can highlight the right field or row, and the "had vs added" save rule (design D6) compares problems by
 * {@link #key()}, never by message text (a rename changes the text but is still the same problem).</p>
 *
 * @param code        a stable code from {@link RuleCodes}
 * @param severity    BLOCK stops Activate (and refuses a Save when it is new); WARN is information only
 * @param componentId the component (identity id) the problem is about, or {@code null} for the whole version
 * @param field       the request property to highlight ({@code "value"}, {@code "baseComponentIds"} …), or
 *                    {@code null}
 * @param detailId    the second thing the problem is about: the base item, the statutory category or the other
 *                    component with the same name; {@code null} when there is none
 * @param message     the text shown to people, exactly as the approved mockup words it
 */
public record RuleProblem(String code, Severity severity, UUID componentId, String field, UUID detailId,
                          String message) {

    /** How serious a problem is. */
    public enum Severity {
        /** Activate is blocked; a Save that adds it is refused (design D6). */
        BLOCK,
        /** Shown to the admin, never blocks anything. */
        WARN
    }

    /**
     * The identity of a problem for "is it new?" comparisons (design D6): code, component and detail, never the
     * message, because a rename changes the message of the same problem.
     */
    public record Key(String code, UUID componentId, UUID detailId) {
    }

    public RuleProblem {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(message, "message");
    }

    /** A blocking problem. */
    public static RuleProblem block(String code, UUID componentId, String field, UUID detailId, String message) {
        return new RuleProblem(code, Severity.BLOCK, componentId, field, detailId, message);
    }

    /** A warning. */
    public static RuleProblem warn(String code, UUID componentId, String field, UUID detailId, String message) {
        return new RuleProblem(code, Severity.WARN, componentId, field, detailId, message);
    }

    /** Whether this problem blocks. */
    public boolean isBlock() {
        return severity == Severity.BLOCK;
    }

    /** The comparison key of design D6. */
    public Key key() {
        return new Key(code, componentId, detailId);
    }

    /** The same problem with another text, e.g. with the reorder prefix {@code Can’t use this order: }. */
    public RuleProblem withMessage(String newMessage) {
        return new RuleProblem(code, severity, componentId, field, detailId, newMessage);
    }
}
