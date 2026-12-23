package in.anytimework.atwbackend.payroll.paystructure.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One line of the Activate dialog's checks (rules §5, design §6.1): ✅ OK, ⚠️ WARN or ⛔ BLOCK. Activate is refused
 * while any line is BLOCK. The OK lines are part of the list on purpose: the approved screen shows them, and the
 * activation-check endpoint returns the screen's exact list.
 *
 * @param code         the {@link RuleCodes} code of the rule; {@code null} on ✅ lines
 * @param componentIds the components the line is about (a merged line such as {@code Duplicate names: …} lists
 *                     all of them); empty on ✅ lines and on lines about the whole version
 */
public record ActivationItem(Status status, String text, String code, List<UUID> componentIds) {

    /** The icon of a line: ✅, ⚠️ or ⛔. */
    public enum Status {
        OK, WARN, BLOCK
    }

    public ActivationItem {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(text, "text");
        componentIds = componentIds == null ? List.of() : List.copyOf(componentIds);
    }

    /** A ✅ line. */
    public static ActivationItem ok(String text) {
        return new ActivationItem(Status.OK, text, null, List.of());
    }

    /** A ⛔ line. */
    public static ActivationItem block(String code, String text, List<UUID> componentIds) {
        return new ActivationItem(Status.BLOCK, text, code, componentIds);
    }

    /** A ⚠️ line. */
    public static ActivationItem warn(String code, String text, List<UUID> componentIds) {
        return new ActivationItem(Status.WARN, text, code, componentIds);
    }

    /** The line for one rule-checker problem, with its own severity and text. */
    public static ActivationItem of(RuleProblem problem) {
        Status status = problem.isBlock() ? Status.BLOCK : Status.WARN;
        List<UUID> ids = problem.componentId() == null ? List.of() : List.of(problem.componentId());
        return new ActivationItem(status, problem.message(), problem.code(), ids);
    }

    /** Whether this line blocks Activate. */
    public boolean isBlock() {
        return status == Status.BLOCK;
    }
}
