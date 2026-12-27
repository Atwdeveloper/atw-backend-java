package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One saved pay terms change of running vacancies (payroll redesign step 2e, table {@code vacancy_pay_change}, V89): a
 * Super Admin's move to a newer Pay Structure version (one vacancy, or every running vacancy of a type) or lock break
 * (one vacancy), with what it did, who saved it, when, why, and whether it was cancelled. Built by
 * {@link VacancyPayChangeQueryService#view}; {@code GET /admin/payroll/vacancies/pay-terms/changes/{changeId}} and the
 * cancel return it. Holds no entity.
 *
 * @param id                    the change; each period it added names it as its {@code changeId} (GET pay-terms)
 * @param kind                  {@code MOVE} or {@code LOCK_BREAK}
 * @param scope                 {@code VACANCY} (one vacancy) or {@code TYPE} (every running vacancy of
 *                              {@code vacancyType}); a lock break is always {@code VACANCY}
 * @param vacancyType           the pay type of the vacancies it changes
 * @param vacancyId             the vacancy, for scope {@code VACANCY}; {@code null} for scope {@code TYPE}
 * @param payStructureVersionId the Pay Structure version a move puts the vacancies on; {@code null} for a lock break
 *                              (each vacancy keeps its version, only its company values change)
 * @param versionNo             that version's number; {@code null} for a lock break
 * @param effectiveFrom         the first day of the new terms (always tomorrow or later when it was saved); days before
 *                              it keep the old terms
 * @param reason                why it was made, as typed; internal (kept for the audit trail), never emailed to
 *                              companies
 * @param changedBy             the Super Admin who saved it; {@code System} when no admin is recorded
 * @param createdAt             when it was saved
 * @param vacanciesChanged      the vacancies that got a new period from {@code effectiveFrom}
 * @param vacanciesSkipped      the vacancies left as they were, each with its reason in {@code details}
 * @param workersToNotify       the different workers assigned to the changed vacancies when it was saved: recorded to
 *                              be told (no worker message is sent yet: there is no worker channel)
 * @param status                {@code SAVED}, or {@code CANCELLED} before its date (its periods were then deleted, so
 *                              they were never used for pay)
 * @param cancelledAt           when it was cancelled; {@code null} while {@code SAVED}
 * @param cancelledBy           the Super Admin who cancelled it; {@code null} while {@code SAVED} ({@code System} when
 *                              no admin is recorded)
 * @param cancelReason          why it was cancelled; {@code null} while {@code SAVED}
 * @param details               every changed vacancy with its value changes and warnings, and every skipped one with
 *                              its reason, as they were when it was saved
 */
public record PayChangeView(UUID id, VacancyPayChangeKind kind, VacancyPayChangeScope scope,
                            PayStructureType vacancyType, UUID vacancyId, UUID payStructureVersionId, Integer versionNo,
                            LocalDate effectiveFrom, String reason, ActorRef changedBy, Instant createdAt,
                            int vacanciesChanged, int vacanciesSkipped, int workersToNotify,
                            VacancyPayChangeStatus status, Instant cancelledAt, ActorRef cancelledBy,
                            String cancelReason, VacancyPayChangeDetails details) {
}
