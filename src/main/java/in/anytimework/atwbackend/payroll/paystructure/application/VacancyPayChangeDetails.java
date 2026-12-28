package in.anytimework.atwbackend.payroll.paystructure.application;

import java.util.List;
import java.util.UUID;

/**
 * The details JSON of a {@code vacancy_pay_change} row (payroll redesign step 2e): every vacancy the change moved or
 * whose lock it broke, with the values that change, and every vacancy it skipped, with the reason. Jackson writes it
 * when the change is saved and reads it back for the change's view and its notice. The periods themselves live in
 * {@code vacancy_pay_structure} (each names its change), so no period id is kept here.
 *
 * <p>The lists are never {@code null}: a missing list (a row written before a list existed, or by a mapper that leaves
 * empty values out) reads back as empty, and every list is copied, so the record can't be changed afterwards.</p>
 *
 * <p><b>Stored contract.</b> Saved in {@code vacancy_pay_change.details}: never rename or remove a component, here or
 * in {@link PayValueChange}, without migrating the stored rows.</p>
 *
 * @param changed the vacancies the change applies to
 * @param skipped the vacancies it left out
 */
public record VacancyPayChangeDetails(List<Changed> changed, List<Skipped> skipped) {

    public VacancyPayChangeDetails {
        changed = changed == null ? List.of() : List.copyOf(changed);
        skipped = skipped == null ? List.of() : List.copyOf(skipped);
    }

    /**
     * One vacancy the change applies to: from the change's date it gets a new period.
     *
     * @param fromVersionId the Pay Structure version of its latest period before the change
     * @param toVersionId   the version from the change's date: the target for a move, the same version for a lock break
     * @param workers       how many workers were assigned to it on the day the change was saved (they are recorded to
     *                      be told)
     * @param valueChanges  the values that change, in calculation order (for a move, the dropped components last)
     * @param warnings      what the checks allowed but the admin should know, e.g. a value that lowers pay
     */
    public record Changed(UUID vacancyId, String vacancyCode, UUID companyId, UUID fromVersionId, int fromVersionNo,
                          UUID toVersionId, int toVersionNo, int workers, List<PayValueChange> valueChanges,
                          List<String> warnings) {

        public Changed {
            valueChanges = valueChanges == null ? List.of() : List.copyOf(valueChanges);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    /**
     * One vacancy the change left out.
     *
     * @param reason why, as a code the screen can group by
     * @param text   why, in a sentence, as the preview showed it
     */
    public record Skipped(UUID vacancyId, String vacancyCode, UUID companyId, PayChangeSkipReason reason, String text) {
    }
}
