package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;

import java.util.List;
import java.util.function.IntFunction;

/**
 * Turns refusals into the one 422 shape every Pay Structure write uses (design §8.1 "422 shape", step 1a's
 * {@code throwIfProblems}): one problem gives its own message; several give
 * {@code The change has N problems. Fix them and try again.}; every problem is one {@code fieldErrors} entry
 * {@code (field, message)}, where {@code field} is the request property it concerns (or {@code null}).
 *
 * <p>Package-private on purpose: only the Pay Structure services build these answers.</p>
 */
final class PayStructureRefusals {

    private PayStructureRefusals() {
    }

    /** 422 when the rule checker refused something; does nothing when {@code refusals} is empty. */
    static void throwIfRefused(List<RuleProblem> refusals) {
        throwIfAny(fieldErrors(refusals));
    }

    /** 422 with these field errors; does nothing when there are none. */
    static void throwIfAny(List<ApiError.FieldError> errors) {
        throwIfAny(errors, n -> "The change has " + n + " problems. Fix them and try again.");
    }

    /**
     * 422 with these field errors, where several problems get {@code severalHeadline.apply(n)} as the message instead
     * of step 1a's "The change has N problems" (Try it changes nothing, so it words its own). One problem still gives
     * its own message. Does nothing when there are none.
     */
    static void throwIfAny(List<ApiError.FieldError> errors, IntFunction<String> severalHeadline) {
        if (errors.isEmpty()) {
            return;
        }
        String message = errors.size() == 1 ? errors.get(0).message() : severalHeadline.apply(errors.size());
        throw new BusinessRuleException(message, List.copyOf(errors));
    }

    /** The {@code fieldErrors} of a refusal list, in the checker's order. */
    static List<ApiError.FieldError> fieldErrors(List<RuleProblem> refusals) {
        return refusals.stream().map(p -> new ApiError.FieldError(p.field(), p.message())).toList();
    }
}
