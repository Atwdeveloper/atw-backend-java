package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What a saved pay terms change did (payroll redesign step 2e): the answer of the move and lock break saves.
 * {@code GET /admin/payroll/vacancies/pay-terms/changes/{changeId}} shows the change again later, as saved.
 *
 * @param changeId          the saved change; cancel it with this id while its date is still ahead
 * @param kind              {@code MOVE} or {@code LOCK_BREAK}
 * @param scope             {@code VACANCY} or {@code TYPE}
 * @param effectiveFrom     the first day of the new terms
 * @param changed           the vacancies that got a new period from {@code effectiveFrom}
 * @param skipped           the vacancies left as they were
 * @param skippedByReason   the skipped vacancies counted by reason
 * @param vacancies         at most {@value VacancyPayChangePlanner#MAX_LISTED} rows: the changed vacancies first, then
 *                          the skipped ones, each by vacancy code
 * @param vacanciesCut      {@code true} when rows were left out of {@code vacancies} (the counts stay complete)
 * @param companiesToNotify the different companies of the changed vacancies: their owners are emailed
 * @param workersToNotify   the different workers assigned to the changed vacancies today, recorded to be told
 * @param notes             who is told and how, in plain sentences
 */
public record PayChangeResultView(UUID changeId, VacancyPayChangeKind kind, VacancyPayChangeScope scope,
                                  LocalDate effectiveFrom, int changed, int skipped, List<SkipCount> skippedByReason,
                                  List<PayChangeVacancyRow> vacancies, boolean vacanciesCut, int companiesToNotify,
                                  int workersToNotify, List<String> notes) {

    public PayChangeResultView {
        skippedByReason = skippedByReason == null ? List.of() : List.copyOf(skippedByReason);
        vacancies = vacancies == null ? List.of() : List.copyOf(vacancies);
        notes = notes == null ? List.of() : List.copyOf(notes);
    }
}
