package in.anytimework.atwbackend.vacancy.domain;

/**
 * Lifecycle of one {@link VacancyRefillSignal} row. {@code OPEN} from the moment
 * {@code vacancy.application.VacancyRefillSignalService#triggerIfEligible} raises it; {@code CLOSED} once
 * a replacement worker is actually assigned via {@code VacancyApplicationService#directAssign} (see
 * {@code VacancyRefillSignalService#closeOpenSignal}). A signal is never deleted, only closed - it is a
 * permanent historical fact that this vacancy's slot needed refilling at this point in time, same
 * "append, never delete" convention as every other audit-shaped table in this module
 * ({@code vacancy_status_history}, {@code vacancy_lock_override_log}).
 *
 * <p>This phase does NOT build a scheduled sweep that closes a stale {@code OPEN} signal once the
 * vacancy's {@code endDate} later becomes too close to be worth refilling any more (the column comment on
 * {@code vacancy_refill_signal.status} in {@code V56__vacancy_refill_signal.sql} documents this as a real,
 * but deliberately deferred, future closing path) - flagged explicitly in this phase's own final report,
 * not silently left as a gap.</p>
 */
public enum VacancyRefillSignalStatus {
    OPEN,
    CLOSED
}
