package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Shift;
import in.anytimework.atwbackend.payroll.application.lookup.PublishedOvertimeVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.PublishedOvertimeVacancyLookup.OvertimeVacancy;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.NumberValue;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The warning when a Payroll Settings change would leave published vacancies with overtime that can never be recorded
 * (plan §18 AO-Q2's reverse case, your answer: warn; payroll redesign step 1h-4). Vacancy publish refuses overtime that
 * starts too long after the shift end for the check-out window ({@link Shift#checkOutWindow}); this catches the same
 * thing when the window shrinks later, on vacancies already published: lowering the forgotten check-out cut-off, or
 * raising the earliest check-in (the next shift's check-in then opens sooner). It never blocks: the change may be
 * right, and the vacancy's "starts after" hours are locked at publish.
 *
 * <p><b>What is checked.</b> The first day the change shortens: the change's date for the cut-off (read on its own
 * date), the day before for the earliest check-in (read on the next date). The other setting is read on its date as
 * scheduled. Each PUBLISHED vacancy that allows overtime and still runs then, with its "starts after" hours in force
 * then (or its first period's, for terms starting later), is warned about only when its overtime was reachable with
 * the old value and isn't with the new one. Not counted, like the publish check: the company's grace, and later
 * scheduled changes of either setting.</p>
 */
@Component
class OvertimeReachWarnings {

    /** The most vacancies one warning lists by code; the rest are counted. */
    static final int MAX_LISTED = 10;

    private final PayrollSettingReader reader;
    private final VacancyPayTermsService payTerms;
    private final ObjectProvider<PublishedOvertimeVacancyLookup> vacancyLookup;

    OvertimeReachWarnings(PayrollSettingReader reader, VacancyPayTermsService payTerms,
                          ObjectProvider<PublishedOvertimeVacancyLookup> vacancyLookup) {
        this.reader = reader;
        this.payTerms = payTerms;
        this.vacancyLookup = vacancyLookup;
    }

    /**
     * The warnings for {@code key} becoming {@code value} from {@code from}, replacing {@code before} (the value in
     * force on that date until now). Empty for every other setting, for a change that only widens the window, and when
     * nothing published loses its overtime.
     */
    List<String> warnings(PayrollSettingKey key, SettingValue value, SettingValue before, LocalDate from) {
        boolean cutOff = key == PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS;
        if (!cutOff && key != PayrollSettingKey.EARLIEST_CHECK_IN_HOURS) {
            return List.of();
        }
        Integer newHours = hours(value);
        Integer oldHours = hours(before);
        // A higher cut-off or a lower earliest check-in only widens the window.
        if (newHours == null || oldHours == null || (cutOff ? newHours >= oldHours : newHours <= oldHours)) {
            return List.of();
        }
        LocalDate day = cutOff ? from : from.minusDays(1);
        Optional<BigDecimal> other = cutOff
                ? reader.number(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, day.plusDays(1))
                : reader.number(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, day);
        PublishedOvertimeVacancyLookup lookup = vacancyLookup.getIfAvailable();
        if (other.isEmpty() || lookup == null) {
            return List.of();
        }
        int otherHours = other.get().intValue();
        List<OvertimeVacancy> vacancies = lookup.findPublishedWithOvertimeRunningOnOrAfter(day);
        if (vacancies.isEmpty()) {
            return List.of();
        }
        Map<UUID, Integer> startsAfter = payTerms.overtimeStartsAfterHours(
                vacancies.stream().map(OvertimeVacancy::vacancyId).toList(), day);
        List<String> lost = new ArrayList<>();
        for (OvertimeVacancy vacancy : vacancies) {
            Integer hours = startsAfter.get(vacancy.vacancyId());
            if (hours == null) {
                continue; // no Overtime Pay in its locked version (Piece Rate)
            }
            Duration oldWindow = window(vacancy, cutOff, oldHours, otherHours);
            Duration newWindow = window(vacancy, cutOff, newHours, otherHours);
            if (Shift.overtimeReachable(hours, oldWindow) && !Shift.overtimeReachable(hours, newWindow)) {
                lost.add(vacancy.vacancyCode() + " (starts after " + hours + " h; "
                        + (newWindow.isZero() ? "no check-out after the shift end"
                           : "check-out taken until " + Shift.windowText(newWindow) + " after the shift end") + ")");
            }
        }
        if (lost.isEmpty()) {
            return List.of();
        }
        String listed = lost.size() <= MAX_LISTED ? String.join(", ", lost)
                : String.join(", ", lost.subList(0, MAX_LISTED)) + " and " + (lost.size() - MAX_LISTED) + " more";
        return List.of("From the " + PayText.date(day) + " shift, no overtime could be recorded on " + lost.size()
                + (lost.size() == 1 ? " published vacancy" : " published vacancies") + " that allow"
                + (lost.size() == 1 ? "s" : "") + " it: a check-out would be taken only until before the overtime "
                + "starts. " + listed + ". " + (lost.size() == 1
                ? "This vacancy is already published, so its" : "These vacancies are already published, so their")
                + " \u201cstarts after\u201d hours are locked. Publishing checks overtime against the settings in force "
                + "on the day of publishing, so a vacancy published before this change takes effect isn't checked "
                + "against it.");
    }

    /** The check-out window of the vacancy's shift with the changed setting at {@code changedHours}. */
    private static Duration window(OvertimeVacancy vacancy, boolean cutOff, int changedHours, int otherHours) {
        return cutOff
                ? Shift.checkOutWindow(vacancy.shiftStartTime(), vacancy.shiftEndTime(), changedHours, otherHours)
                : Shift.checkOutWindow(vacancy.shiftStartTime(), vacancy.shiftEndTime(), otherHours, changedHours);
    }

    private static Integer hours(SettingValue value) {
        return value instanceof NumberValue number ? number.number().intValue() : null;
    }
}
