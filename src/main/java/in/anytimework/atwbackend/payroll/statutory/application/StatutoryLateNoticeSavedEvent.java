package in.anytimework.atwbackend.payroll.statutory.application;

import java.util.Objects;
import java.util.UUID;

/**
 * A Super Admin saved a late government notice (step 2a-3, plan §18 AS-22, AT-5): a statutory change from a date that
 * had already started, saved with the late-notice option. Published by {@link StatutoryService#changeFromDate} inside
 * the transaction that saved the version, and by nothing else; payroll's arrears listener posts the notice's arrears
 * right after that transaction commits (the nightly job checks again every night, and picks up a notice whose event
 * was lost).
 *
 * <p>Spring Modulith's event publication registry (the {@code event_publication} table, the transactional outbox the
 * other events use) stores it in that transaction, so a save that rolls back publishes nothing. A version is saved
 * once, so no two events carry the same id: each serialized event is unique without an event id of its own.</p>
 *
 * <p><b>Stored contract.</b> This class's fully-qualified name is saved in {@code event_publication.event_type} and its
 * field in {@code serialized_event}: never rename, move or reshape it without migrating the stored rows, or the
 * publications still outstanding can't be read back.</p>
 *
 * @param statutoryCategoryVersionId the saved late notice (its statutory category version)
 */
public record StatutoryLateNoticeSavedEvent(UUID statutoryCategoryVersionId) {

    public StatutoryLateNoticeSavedEvent {
        Objects.requireNonNull(statutoryCategoryVersionId, "statutoryCategoryVersionId");
    }
}
