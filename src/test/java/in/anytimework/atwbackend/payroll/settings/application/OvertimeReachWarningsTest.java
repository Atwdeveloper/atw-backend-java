package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.application.lookup.PublishedOvertimeVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.PublishedOvertimeVacancyLookup.OvertimeVacancy;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.NumberValue;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The Payroll Settings warning about published overtime that a change would make impossible to record (plan §18
 * AO-Q2's reverse case, payroll redesign step 1h-4), with the reads mocked: which changes are checked, on which day,
 * which vacancies are named (only those whose overtime was reachable and no longer is), and the text.
 */
class OvertimeReachWarningsTest {

    /** A Sunday; the cut-off is checked on the change's date, the earliest check-in on the day before. */
    private static final LocalDate FROM = LocalDate.of(2027, 1, 10);
    private static final LocalTime NINE = LocalTime.of(9, 0);
    private static final LocalTime SIX_PM = LocalTime.of(18, 0);

    private final PayrollSettingReader reader = mock(PayrollSettingReader.class);
    private final VacancyPayTermsService payTerms = mock(VacancyPayTermsService.class);
    private final PublishedOvertimeVacancyLookup lookup = mock(PublishedOvertimeVacancyLookup.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<PublishedOvertimeVacancyLookup> provider = mock(ObjectProvider.class);
    private final OvertimeReachWarnings warnings = new OvertimeReachWarnings(reader, payTerms, provider);

    // =================================================================================== which changes are checked

    @Test
    void otherSettings_andChangesThatOnlyWidenTheWindow_areNotChecked() {
        assertThat(warnings.warnings(PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES, hours(10), hours(30), FROM))
                .isEmpty();
        assertThat(warnings.warnings(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, hours(5), hours(4), FROM))
                .as("a higher cut-off").isEmpty();
        assertThat(warnings.warnings(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, hours(1), hours(2), FROM))
                .as("a lower earliest check-in").isEmpty();
        assertThat(warnings.warnings(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, hours(1), null, FROM))
                .as("no value in force before").isEmpty();
        verifyNoInteractions(reader, payTerms, lookup, provider);
    }

    // ==================================================================================================== the cut-off

    /**
     * A cut-off lowered from 4 to 1 hour, on 09:00-18:00 shifts (the next check-in opens at 07:00, so the window is
     * the cut-off): overtime starting 1 hour after the shift end was reachable and no longer is, so that vacancy is
     * named. Overtime starting at once stays reachable; overtime starting after 4 hours never was (publish would have
     * refused it, so it isn't this change's doing); a vacancy without Overtime Pay in its terms (Piece Rate) has no
     * hours and is passed over.
     */
    @Test
    void aLowerCutOff_namesTheVacanciesWhoseOvertimeItMakesUnreachable() {
        OvertimeVacancy losesIt = vacancy("VAC0000001", NINE, SIX_PM);
        OvertimeVacancy startsAtOnce = vacancy("VAC0000002", NINE, SIX_PM);
        OvertimeVacancy neverReachable = vacancy("VAC0000003", NINE, SIX_PM);
        OvertimeVacancy pieceRate = vacancy("VAC0000004", NINE, SIX_PM);
        List<OvertimeVacancy> published = List.of(losesIt, startsAtOnce, neverReachable, pieceRate);
        when(provider.getIfAvailable()).thenReturn(lookup);
        when(reader.number(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, FROM.plusDays(1)))
                .thenReturn(Optional.of(new BigDecimal("2")));
        when(lookup.findPublishedWithOvertimeRunningOnOrAfter(FROM)).thenReturn(published);
        when(payTerms.overtimeStartsAfterHours(ids(published), FROM)).thenReturn(Map.of(
                losesIt.vacancyId(), 1, startsAtOnce.vacancyId(), 0, neverReachable.vacancyId(), 4));

        List<String> result = warnings.warnings(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, hours(1), hours(4),
                FROM);

        assertThat(result).containsExactly("From the " + PayText.date(FROM) + " shift, no overtime could be recorded "
                + "on 1 published vacancy that allows it: a check-out would be taken only until before the overtime "
                + "starts. VAC0000001 (starts after 1 h; check-out taken until 1 h after the shift end). This vacancy is "
                + "already published, so its \u201cstarts after\u201d hours are locked. Publishing checks overtime "
                + "against the settings in force on the day of publishing, so a vacancy published before this change "
                + "takes effect isn't checked against it.");
    }

    @Test
    void aLowerCutOff_thatNoPublishedVacancyFeels_warnsNothing() {
        OvertimeVacancy startsAtOnce = vacancy("VAC0000002", NINE, SIX_PM);
        when(provider.getIfAvailable()).thenReturn(lookup);
        when(reader.number(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, FROM.plusDays(1)))
                .thenReturn(Optional.of(new BigDecimal("2")));
        when(lookup.findPublishedWithOvertimeRunningOnOrAfter(FROM)).thenReturn(List.of(startsAtOnce));
        when(payTerms.overtimeStartsAfterHours(ids(List.of(startsAtOnce)), FROM))
                .thenReturn(Map.of(startsAtOnce.vacancyId(), 0));

        assertThat(warnings.warnings(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, hours(1), hours(4), FROM))
                .isEmpty();
    }

    @Test
    void withNoPublishedOvertimeVacancy_thePayTermsAreNotRead() {
        when(provider.getIfAvailable()).thenReturn(lookup);
        when(reader.number(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, FROM.plusDays(1)))
                .thenReturn(Optional.of(new BigDecimal("2")));
        when(lookup.findPublishedWithOvertimeRunningOnOrAfter(FROM)).thenReturn(List.of());

        assertThat(warnings.warnings(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, hours(1), hours(4), FROM))
                .isEmpty();
        verifyNoInteractions(payTerms);
    }

    @Test
    void withoutTheOtherSetting_orTheVacancyLookup_nothingIsWarned() {
        when(reader.number(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, FROM.plusDays(1))).thenReturn(Optional.empty());
        when(provider.getIfAvailable()).thenReturn(lookup);
        assertThat(warnings.warnings(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, hours(1), hours(4), FROM))
                .as("no earliest check-in in force").isEmpty();

        when(reader.number(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, FROM.plusDays(1)))
                .thenReturn(Optional.of(new BigDecimal("2")));
        when(provider.getIfAvailable()).thenReturn(null);
        assertThat(warnings.warnings(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, hours(1), hours(4), FROM))
                .as("no vacancy module (a sliced test context)").isEmpty();
        verifyNoInteractions(lookup, payTerms);
    }

    // ========================================================================================== the earliest check-in

    /**
     * An earliest check-in raised from 2 to 12 hours is checked on the day before the change (that day's check-out
     * window ends when the changed date's check-in opens), with the cut-off in force that day. A long 06:00-02:30
     * shift (20 h 30 min) had 1 h 30 min after its end; now the next check-in opens before it ends, so no check-out
     * is taken after the shift end at all.
     */
    @Test
    void aLaterEarliestCheckIn_isCheckedOnTheDayBefore_andCanLeaveNoCheckOutAfterTheShiftEnd() {
        LocalDate dayBefore = FROM.minusDays(1);
        OvertimeVacancy nightShift = vacancy("VAC0000100", LocalTime.of(6, 0), LocalTime.of(2, 30));
        when(provider.getIfAvailable()).thenReturn(lookup);
        when(reader.number(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, dayBefore))
                .thenReturn(Optional.of(new BigDecimal("4")));
        when(lookup.findPublishedWithOvertimeRunningOnOrAfter(dayBefore)).thenReturn(List.of(nightShift));
        when(payTerms.overtimeStartsAfterHours(ids(List.of(nightShift)), dayBefore))
                .thenReturn(Map.of(nightShift.vacancyId(), 1));

        List<String> result = warnings.warnings(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, hours(12), hours(2), FROM);

        assertThat(result).singleElement().asString()
                .startsWith("From the " + PayText.date(dayBefore) + " shift, no overtime could be recorded on 1 ")
                .contains("VAC0000100 (starts after 1 h; no check-out after the shift end).");
        verify(lookup).findPublishedWithOvertimeRunningOnOrAfter(dayBefore);
    }

    // ===================================================================================================== many named

    /** Twelve vacancies lose their overtime: the first ten are named, the rest counted. */
    @Test
    void manyVacancies_theFirstTenAreNamed_andTheRestCounted() {
        List<OvertimeVacancy> published = new ArrayList<>();
        Map<UUID, Integer> startsAfter = new HashMap<>();
        for (int i = 1; i <= 12; i++) {
            OvertimeVacancy vacancy = vacancy("VAC%07d".formatted(i), NINE, SIX_PM);
            published.add(vacancy);
            startsAfter.put(vacancy.vacancyId(), 2);
        }
        when(provider.getIfAvailable()).thenReturn(lookup);
        when(reader.number(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, FROM.plusDays(1)))
                .thenReturn(Optional.of(new BigDecimal("2")));
        when(lookup.findPublishedWithOvertimeRunningOnOrAfter(FROM)).thenReturn(published);
        when(payTerms.overtimeStartsAfterHours(anyCollection(), any(LocalDate.class))).thenReturn(startsAfter);

        String warning = warnings.warnings(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, hours(2), hours(4), FROM)
                .getFirst();

        assertThat(warning).contains("on 12 published vacancies that allow it:")
                .contains("VAC0000010 (starts after 2 h; check-out taken until 2 h after the shift end) and 2 more.")
                .doesNotContain("VAC0000011")
                .contains("These vacancies are already published, so their \u201cstarts after\u201d hours are locked.");
    }

    // ======================================================================================================= helpers

    private static NumberValue hours(int hours) {
        return new NumberValue(BigDecimal.valueOf(hours));
    }

    private static OvertimeVacancy vacancy(String code, LocalTime start, LocalTime end) {
        return new OvertimeVacancy(UUID.randomUUID(), code, start, end);
    }

    private static List<UUID> ids(List<OvertimeVacancy> vacancies) {
        return vacancies.stream().map(OvertimeVacancy::vacancyId).toList();
    }
}
