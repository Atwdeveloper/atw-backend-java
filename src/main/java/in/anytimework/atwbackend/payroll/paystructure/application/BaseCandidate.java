package in.anytimework.atwbackend.payroll.paystructure.application;

import java.util.Objects;
import java.util.UUID;

/**
 * One entry of "Of which components?" (rules §3.2): a component another component may use as its base. ONE record
 * everywhere (form-rules, validate, the version detail; design §8.1), so the frontend renders the list the same way
 * in every place.
 *
 * @param componentId the identity id to send back in {@code baseComponentIds}
 * @param name        the component's current name ({@code (missing component)} for a dangling id in
 *                    {@code droppedBaseItems})
 * @param extraPay    the candidate is an Extra Pay item
 * @param label       what the tick box shows: the name, plus {@code  (Extra Pay)} when an Extra Pay item is offered
 *                    to a Breakup or Benefits component (mockup L1175)
 */
public record BaseCandidate(UUID componentId, String name, boolean extraPay, String label) {

    public BaseCandidate {
        Objects.requireNonNull(componentId, "componentId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(label, "label");
    }
}
