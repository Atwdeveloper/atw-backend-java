package in.anytimework.atwbackend.masterdata.application.lookup;

import java.util.Objects;
import java.util.UUID;

/**
 * A minimum wage rate was saved or withdrawn (payroll redesign step 2d, AS-34): {@link Kind#SAVED} when a rate is
 * created (a future-dated rate, or a late government notice), {@link Kind#WITHDRAWN} when a rate that hadn't started
 * is switched off. Published by {@code MinimumWageRateService} inside the transaction that saved or switched off the
 * rate, and by nothing else; payroll's change-notice listener ({@code payroll.change-notice.minimum-wage}) emails the
 * affected companies' owners right after that transaction commits.
 *
 * <p>Spring Modulith's event publication registry (the {@code event_publication} table, the transactional outbox the
 * other events use) stores it in that transaction, so a save that rolls back publishes nothing. A rate is saved once
 * and switched off at most once (a rate switched off stays off), so no two events carry the same id and kind: each
 * serialized event is unique without an event id of its own.</p>
 *
 * <p><b>Stored contract.</b> This class's fully-qualified name is saved in {@code event_publication.event_type} and its
 * fields (the id, and the kind's name) in {@code serialized_event}: never rename, move or reshape it, or rename a
 * {@link Kind}, without migrating the stored rows, or the publications still outstanding can't be read back.</p>
 *
 * @param minimumWageRateId the rate saved or switched off (a {@code minimum_wage_rate} row)
 * @param kind              what happened to it
 */
public record MinimumWageRateChangedEvent(UUID minimumWageRateId, Kind kind) {

    public MinimumWageRateChangedEvent {
        Objects.requireNonNull(minimumWageRateId, "minimumWageRateId");
        Objects.requireNonNull(kind, "kind");
    }

    /** What happened to the rate. Stored by name: never rename a value (see the class Javadoc). */
    public enum Kind {
        /** A new rate was saved: a future-dated rate, or a late government notice. */
        SAVED,
        /** A rate that hadn't started yet was switched off before its date. */
        WITHDRAWN
    }
}
