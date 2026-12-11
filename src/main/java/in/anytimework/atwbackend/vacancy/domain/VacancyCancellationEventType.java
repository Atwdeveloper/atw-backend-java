package in.anytimework.atwbackend.vacancy.domain;

/**
 * What kind of event a {@link VacancyCancellation} row records. The business rules this module was
 * built from mention a combined "(not-yet-built) cancellation/shortening flow" (see {@link Vacancy}'s
 * {@code endDate} lock rule) without fully specifying it, which is this enum's best-effort reading of
 * that phrase: a full {@code CANCELLATION} (vacancy moves to {@link VacancyStatus#CANCELLED}) versus a
 * {@code SHORTENING} (an already-published vacancy's {@code endDate} is moved earlier than its current
 * value, which {@link Vacancy#updateEndDate} alone cannot do once published).
 *
 * <p><strong>Not wired to any column - flagged for developer decision.</strong> {@code V45__vacancy.sql}
 * (the authoritative schema for this phase) gives {@code vacancy_cancellation} no {@code event_type}
 * column - only {@code vacancy_id}/{@code tier_id}/{@code reason}/{@code cancelled_by_admin_id} - and
 * its own migration comment explicitly says the real tiering/cancellation design is "not specified yet
 * and is deliberately NOT guessed here... Confirm the real design before building on this." This type
 * is defined now, as asked, so the name exists for Phase 2 to adopt, but {@link VacancyCancellation} is
 * deliberately left without a field for it rather than inventing a migration column the schema stage
 * never created. Treat both the two values above and their omission from the schema as open questions
 * for Phase 2 design, not settled behavior.</p>
 */
public enum VacancyCancellationEventType {
    CANCELLATION,
    SHORTENING
}
