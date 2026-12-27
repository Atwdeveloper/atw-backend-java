package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;

import java.util.Objects;
import java.util.UUID;

/**
 * A payroll change that companies are told about was saved (payroll redesign step 2d, owner decision of 26 Dec 2026): a
 * statutory version from a date (future, or a late government notice), a Payroll Settings value from a date whose
 * setting affects running vacancies, or (step 2e, owner decision AW-3 of 27 Dec 2026) a Super Admin's pay terms change
 * of running vacancies from a future date: a move to a newer Pay Structure version, or a lock break. Published inside
 * the transaction that saved the change, by {@code StatutoryService.changeFromDate},
 * {@code PayrollSettingService.schedule} and {@code VacancyPayChangeService} (its move and lock break saves, through
 * its writer), and by nothing else (a minimum wage rate has masterdata's own event); {@link ChangeNoticeListener}
 * emails the affected companies' owners right after that transaction commits.
 *
 * <p>Spring Modulith's event publication registry (the {@code event_publication} table, the transactional outbox the
 * other events use) stores it in that transaction, so a save that rolls back publishes nothing. A change is saved once,
 * so no two events carry the same source: each serialized event is unique without an event id of its own. A pay terms
 * change that moves many vacancies is still one saved change (one {@code vacancy_pay_change} row), so it publishes one
 * event, and its companies get one notice.</p>
 *
 * <p><b>Stored contract.</b> This class's fully-qualified name is saved in {@code event_publication.event_type} and its
 * fields (the kind's name and the id) in {@code serialized_event}: never rename, move or reshape it, or rename a
 * {@link ChangeSourceKind}, without migrating the stored rows, or the publications still outstanding can't be read
 * back.</p>
 *
 * @param sourceKind what was saved: {@link ChangeSourceKind#STATUTORY_VERSION},
 *                   {@link ChangeSourceKind#PAYROLL_SETTING} or {@link ChangeSourceKind#VACANCY_PAY_CHANGE}
 * @param sourceId   the saved row: the statutory category version, the {@code payroll_setting} row, or the
 *                   {@code vacancy_pay_change} row
 */
public record PayrollChangeSavedEvent(ChangeSourceKind sourceKind, UUID sourceId) {

    public PayrollChangeSavedEvent {
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(sourceId, "sourceId");
    }
}
