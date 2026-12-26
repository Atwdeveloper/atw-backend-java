package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;

import java.util.Objects;
import java.util.UUID;

/**
 * A payroll change that companies are told about was cancelled before its date (payroll redesign step 2d): a future
 * statutory version, or a future Payroll Settings value whose setting affects running vacancies. Published inside the
 * transaction that cancelled it, by {@code StatutoryService.cancelFutureVersion} and {@code PayrollSettingService.cancel},
 * and by nothing else (a minimum wage rate has masterdata's own event); {@link ChangeNoticeListener} tells the companies
 * that were told about the change right after that transaction commits.
 *
 * <p>Spring Modulith's event publication registry (the {@code event_publication} table) stores it in that transaction,
 * so a cancel that rolls back publishes nothing. A change is cancelled at most once, so no two events carry the same
 * source: each serialized event is unique without an event id of its own.</p>
 *
 * <p><b>Stored contract.</b> This class's fully-qualified name is saved in {@code event_publication.event_type} and its
 * fields (the kind's name and the id) in {@code serialized_event}: never rename, move or reshape it, or rename a
 * {@link ChangeSourceKind}, without migrating the stored rows, or the publications still outstanding can't be read
 * back.</p>
 *
 * @param sourceKind what was cancelled: {@link ChangeSourceKind#STATUTORY_VERSION} or
 *                   {@link ChangeSourceKind#PAYROLL_SETTING}
 * @param sourceId   the cancelled row: the statutory category version, or the {@code payroll_setting} row
 */
public record PayrollChangeWithdrawnEvent(ChangeSourceKind sourceKind, UUID sourceId) {

    public PayrollChangeWithdrawnEvent {
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(sourceId, "sourceId");
    }
}
