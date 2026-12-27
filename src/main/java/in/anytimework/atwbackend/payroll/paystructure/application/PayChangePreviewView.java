package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.changenotice.application.ChangeImpactView;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeScope;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What a pay terms change would do, before it is saved (payroll redesign step 2e): the move and lock break previews.
 * Saves nothing. Saving runs every check again, so a preview never has to come first and never blocks the save.
 *
 * @param kind            {@code MOVE} or {@code LOCK_BREAK}
 * @param scope           {@code VACANCY} or {@code TYPE}; a lock break is always {@code VACANCY}
 * @param effectiveFrom   the first day of the new terms
 * @param target          the version a move puts the vacancies on; {@code null} for a lock break
 * @param impact          2d's counts of the vacancies, workers and companies the change reaches (the changing
 *                        vacancies only); saving emails those companies
 * @param money           the change per day in money
 * @param toChange        the vacancies that would get a new period
 * @param skipped         the vacancies that would stay as they are
 * @param workersToNotify the different workers assigned today to the changing vacancies: saving records them to be told
 * @param skippedByReason the skipped vacancies counted by reason
 * @param vacancies       at most {@value VacancyPayChangePlanner#MAX_LISTED} rows: the changing vacancies first, then
 *                        the skipped ones, each by vacancy code
 * @param vacanciesCut    {@code true} when rows were left out of {@code vacancies} (the counts stay complete)
 * @param notes           what the preview and the save do, in plain sentences (the money's own notes are in
 *                        {@code money.notes})
 */
public record PayChangePreviewView(VacancyPayChangeKind kind, VacancyPayChangeScope scope, LocalDate effectiveFrom,
                                   Target target, ChangeImpactView impact, PayChangeMoney money, int toChange,
                                   int skipped, int workersToNotify, List<SkipCount> skippedByReason,
                                   List<PayChangeVacancyRow> vacancies, boolean vacanciesCut, List<String> notes) {

    public PayChangePreviewView {
        skippedByReason = skippedByReason == null ? List.of() : List.copyOf(skippedByReason);
        vacancies = vacancies == null ? List.of() : List.copyOf(vacancies);
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    /**
     * The version a move puts the vacancies on.
     *
     * @param payStructureVersionId the ACTIVE version
     * @param vacancyType           its Pay Structure's vacancy type
     * @param versionNo             its number
     * @param versionEffectiveFrom  the day the version itself starts (on or before the change's date)
     */
    @Schema(name = "PayChangePreviewTarget", description = "The Pay Structure version a move puts the vacancies on.")
    public record Target(UUID payStructureVersionId, PayStructureType vacancyType, int versionNo,
                         LocalDate versionEffectiveFrom) {
    }
}
