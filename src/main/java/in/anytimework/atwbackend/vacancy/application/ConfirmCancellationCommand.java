package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.CancellationAction;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * A confirmed cancel or shorten (step 2h).
 *
 * @param newEndDate  SHORTEN only: the new end date
 * @param fingerprint the preview's fingerprint: the confirm is refused when the charge worked out now differs
 * @param requestedBy who at the company asked, when and how (e.g. "Ravi, HR, phoned 20:30")
 * @param requestId   the screen's key for this confirm: the same key again answers the first confirm
 */
public record ConfirmCancellationCommand(CancellationAction action, LocalDate newEndDate, String fingerprint,
                                         String requestedBy, UUID requestId) {

    public ConfirmCancellationCommand {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(requestId, "requestId");
    }
}
