package in.anytimework.atwbackend.payroll.paystructure.application;

import java.util.List;
import java.util.UUID;

/**
 * One vacancy of a pay terms change's preview or save result (payroll redesign step 2e): whether it changes or is
 * skipped and why, the values that change, and what the checks of the new terms said.
 *
 * @param vacancyId     the vacancy
 * @param vacancyCode   its code
 * @param companyId     its company
 * @param companyName   the company's name; {@code (company not found)} when it can't be found
 * @param workers       the workers assigned to it today
 * @param fromVersionNo the number of the Pay Structure version of its latest period; {@code null} when it has none
 * @param toVersionNo   the version number of the new terms: the version moved to, or for a lock break its own version;
 *                      {@code null} when unknown
 * @param outcome       {@code CHANGE} (gets a new period from the change's date) or {@code SKIP} (stays as it is)
 * @param skipReason    why it is skipped; {@code null} for {@code CHANGE}
 * @param skipText      the skip reason in a plain sentence; {@code null} for {@code CHANGE}
 * @param valueChanges  the company values that change, and why; empty when it is skipped before its values are worked
 *                      out
 * @param blocks        what refuses the new terms (a skip with reason {@code BLOCKED}); empty otherwise
 * @param warnings      what the new terms' quote warns about, the minimum-wage and gross pay cap warnings, and one
 *                      warning per value that lowers pay for its current workers (nothing is enforced for those)
 */
public record PayChangeVacancyRow(UUID vacancyId, String vacancyCode, UUID companyId, String companyName, int workers,
                                  Integer fromVersionNo, Integer toVersionNo, Outcome outcome,
                                  PayChangeSkipReason skipReason, String skipText, List<PayValueChange> valueChanges,
                                  List<String> blocks, List<String> warnings) {

    public PayChangeVacancyRow {
        valueChanges = valueChanges == null ? List.of() : List.copyOf(valueChanges);
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    /** What the change does to the vacancy. */
    public enum Outcome {
        /** It gets a new pay terms period from the change's date. */
        CHANGE,
        /** It stays as it is; {@code skipReason} says why. */
        SKIP
    }
}
