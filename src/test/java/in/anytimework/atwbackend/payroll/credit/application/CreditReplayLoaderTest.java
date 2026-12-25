package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote.StatutoryVersionUsed;
import in.anytimework.atwbackend.payroll.credit.application.CreditReplayLoader.ReplayRules;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.EngineFixtures;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.LockedTerms;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.PreparedLaw;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryEligibilityService.Decision;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link CreditReplayLoader}: what re-running the saved credits of one day needs, and when it refuses (plan §18 AS,
 * step 2a-1). A correction is measured against the original's own calculation, so the loader hands out the day's rules
 * only while the day's pay terms and statutory law are exactly the ones its credits were paid under, and each credit's
 * snapshot still gives back the inputs it was worked out from.
 *
 * <p>How the test is wired: {@link PayRulesReader} and the statutory line repository are Mockito mocks; each original's
 * snapshot is written with the real Jackson mapper exactly as the credit writer saves it
 * ({@code CreditRules.snapshotJson}) and read back by the loader with the same mapper. No Spring, no database: the
 * real credits of every type are re-run in {@link CreditReplayIntegrationTest}.</p>
 */
class CreditReplayLoaderTest {

    /** A Tuesday in November 2026. */
    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final LocalDate FIRST_OF_APRIL = LocalDate.of(2026, 4, 1);
    private static final Instant CREDITED_AT = Instant.parse("2026-11-10T13:00:00Z");
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);

    private static final String TERMS_CHANGED = "The vacancy's pay terms for 10-Nov-2026 changed after the day was"
            + " paid, so it can't be corrected.";
    private static final String LAW_CHANGED = "The statutory rules for 10-Nov-2026 changed after the day was paid (a"
            + " late government notice), so it can't be corrected until arrears for that notice exist.";
    private static final String CANT_REPRODUCE = "The day credit of 10-Nov-2026 can't be worked out again exactly"
            + " from what it saved, so it can't be corrected safely. Nothing was changed.";

    private static final UUID APPLICATION = id("vacancy application");
    private static final UUID VACANCY = id("vacancy");
    private static final UUID WORKER = id("worker");
    private static final UUID COMPANY = id("company");
    private static final UUID DESIGNATION = id("designation");
    private static final UUID ADDRESS = id("company address");
    private static final UUID ATTENDANCE = id("attendance");
    private static final UUID ORIGINAL = id("original day credit");
    private static final UUID VACANCY_PAY_STRUCTURE = id("vacancy pay structure");
    private static final UUID PAY_STRUCTURE_VERSION = id("pay structure version");
    private static final UUID MINIMUM_WAGE_RATE = id("minimum wage rate");
    private static final UUID NIGHT_SHIFT_PAY = id("Night Shift Pay");

    private static final UUID EPF = id("category EPF");
    private static final UUID ESIC = id("category ESIC");
    private static final UUID EMPLOYEE_PF = id("Employee PF");
    private static final UUID EMPLOYER_EPF = id("Employer EPF");
    private static final UUID EMPLOYEE_ESIC = id("Employee ESIC");
    private static final UUID EMPLOYER_ESIC = id("Employer ESIC");
    /** EPF for everyone (only Employee PF has a monthly ceiling); ESIC up to a wage limit. */
    private static final StatutoryLaw LAW = new StatutoryLaw(List.of(
            new StatutoryLaw.Category(EPF, "EPF", "EPF", true, true, true, EligibilityRule.EVERYONE,
                    EligibilityPeriod.MONTH, List.of(
                    lawRow(EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, "12", "15000"),
                    lawRow(EMPLOYER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67", null))),
            new StatutoryLaw.Category(ESIC, "ESIC", "ESIC", true, true, false, EligibilityRule.WAGE_LIMIT,
                    EligibilityPeriod.HALF_YEAR, List.of(
                    lawRow(EMPLOYEE_ESIC, "Employee ESIC", PaidBy.WORKER, "0.75", null),
                    lawRow(EMPLOYER_ESIC, "Employer ESIC", PaidBy.COMPANY, "3.25", null)))));
    /** Each statutory row's rate row on the date: what a statutory line saved for the day names. */
    private static final Map<UUID, UUID> RATE_IDS = Map.of(
            EMPLOYEE_PF, id("rate Employee PF"),
            EMPLOYER_EPF, id("rate Employer EPF"),
            EMPLOYEE_ESIC, id("rate Employee ESIC"),
            EMPLOYER_ESIC, id("rate Employer ESIC"));
    /** The category versions in force on the date, both since April 2026. */
    private static final List<StatutoryVersionUsed> VERSIONS = List.of(
            new StatutoryVersionUsed(EPF, "EPF", "EPF", id("EPF version of April 2026"), FIRST_OF_APRIL),
            new StatutoryVersionUsed(ESIC, "ESIC", "ESIC", id("ESIC version of April 2026"), FIRST_OF_APRIL));
    /** EPF applies (everyone); ESIC doesn't this half-year (the wages are above its limit). */
    private static final List<Decision> DECISIONS = List.of(
            new Decision(EPF, "EPF", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), true,
                    LocalDate.of(2026, 11, 2), true),
            new Decision(ESIC, "ESIC", LocalDate.of(2026, 10, 1), LocalDate.of(2027, 3, 31), false,
                    LocalDate.of(2026, 10, 5), true));
    /** The locked version's Pay Structure, and the same as the engine gets it (with the designation's switches). */
    private static final PayStructureSpec SPEC = new PayStructureSpec(PayStructureType.DAILY, List.of(), Map.of());
    private static final PayStructureSpec SPEC_FOR_ENGINE = new PayStructureSpec(PayStructureType.DAILY, List.of(),
            Map.of(EPF, true, ESIC, true));
    private static final Map<UUID, BigDecimal> COMPANY_VALUES = Map.of(NIGHT_SHIFT_PAY, new BigDecimal("50"));
    /** The vacancy's terms on the date: the lock period and Pay Structure version the day was paid under. */
    private static final LockedTerms TERMS = new LockedTerms(VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION, 1, SPEC,
            List.of(), COMPANY_VALUES);
    /** The statutory law on the date: the versions above, with today's rule-checker note. */
    private static final PreparedLaw LAW_OF_THE_DAY = new PreparedLaw(SPEC_FOR_ENGINE,
            List.of("Today's rule-checker note"), LAW, List.of(), RATE_IDS, VERSIONS);

    private final PayRulesReader payRules = mock(PayRulesReader.class);
    private final PayrollCreditStatutoryRepository statutoryLines = mock(PayrollCreditStatutoryRepository.class);
    private final JsonMapper json = new JsonMapper();
    private final CreditReplayLoader loader = new CreditReplayLoader(payRules, statutoryLines, json);

    // =================================================================================================================
    // The day's own terms and law: the rules
    // =================================================================================================================

    /**
     * The day's terms and law are the ones the credit was paid under, so the loader gives the rules; and the original's
     * engine input is its snapshot's, verbatim (the reproduce guard runs it to get the saved credit back): the rate it
     * was paid at though the vacancy's rate was raised since (Q4), its half day though the corrected day is whole, its
     * settings and rule-checker note rather than today's, the month's totals at the time and its eligibility.
     */
    @Test
    void theDaysOwnTermsAndLaw_giveTheRules_andTheOriginalsInputIsItsSnapshotVerbatim() {
        givenTheDaysTermsAndLaw();
        when(statutoryLines.findByPayrollCreditIdIn(Set.of(ORIGINAL))).thenReturn(List.of(
                statutoryLine(EMPLOYEE_PF, PaidBy.WORKER, "42", RATE_IDS.get(EMPLOYEE_PF)),
                statutoryLine(EMPLOYER_EPF, PaidBy.COMPANY, "12.845", RATE_IDS.get(EMPLOYER_EPF))));
        PayrollCredit original = dayCredit(snapshotJson(snapshot(VERSIONS)));

        ReplayRules rules = loader.load(corrected(), List.of(original));

        assertThat(rules.terms()).isSameAs(TERMS);
        assertThat(rules.law()).isSameAs(LAW_OF_THE_DAY);
        assertThat(rules.snapshots()).containsOnlyKeys(ORIGINAL);
        assertThat(rules.statutoryVersions(original)).isEqualTo(VERSIONS);
        verify(statutoryLines).findByPayrollCreditIdIn(Set.of(ORIGINAL));

        PayInput input = rules.originalInput(original);
        assertThat(input.spec()).isSameAs(SPEC_FOR_ENGINE);
        assertThat(input.law()).isSameAs(LAW);
        assertThat(input.companyValues()).isEqualTo(COMPANY_VALUES);
        assertThat(input.settings()).isEqualTo(EngineFixtures.settings());
        assertThat(input.structureNotes()).containsExactly("The rule-checker note when the day was paid");
        PayInput.Credit credit = input.credit();
        assertThat(credit.kind()).isEqualTo(CreditKind.DAY);
        assertThat(credit.payRate()).isEqualByComparingTo("700");
        assertThat(credit.hours()).isEqualByComparingTo("8");
        assertThat(credit.units()).isNull();
        assertThat(credit.daysInMonth()).isEqualTo(30);
        assertThat(credit.workedShifts()).isEqualTo(1);
        assertThat(credit.minimumDailyWage()).isEqualByComparingTo("283");
        assertThat(credit.workerAge()).isEqualTo(36);
        assertThat(credit.notEligibleCategoryIds()).containsExactly(ESIC);
        assertThat(credit.nightShift()).isTrue();
        assertThat(credit.alreadyThisMonth()).containsOnlyKeys(EMPLOYEE_PF);
        assertThat(credit.alreadyThisMonth().get(EMPLOYEE_PF)).isEqualByComparingTo("600");
        assertThat(credit.overtimeHours()).isNull();
        assertThat(credit.share()).isEqualByComparingTo("0.5");
    }

    // =================================================================================================================
    // The statutory law changed after the day was paid
    // =================================================================================================================

    /**
     * The second law check, line by line, on top of the version check: the snapshot names the day's category versions,
     * but a saved statutory line names another rate row than the day's law has for its row. The day was paid under
     * other statutory rules than the ones in force for it now, and re-running it would post the rules' difference as if
     * it were the corrected facts: refused as a law change (its arrears come with step 2a-3), not as a credit that
     * can't be worked out again.
     */
    @Test
    void aSavedStatutoryLineOnAnotherRateRowThanTheDaysLaw_isRefusedAsALawChange() {
        givenTheDaysTermsAndLaw();
        when(statutoryLines.findByPayrollCreditIdIn(Set.of(ORIGINAL))).thenReturn(List.of(
                statutoryLine(EMPLOYEE_PF, PaidBy.WORKER, "42", RATE_IDS.get(EMPLOYEE_PF)),
                statutoryLine(EMPLOYER_EPF, PaidBy.COMPANY, "12.845", id("an earlier rate row of Employer EPF"))));
        PayrollCredit original = dayCredit(snapshotJson(snapshot(VERSIONS)));

        assertThatThrownBy(() -> loader.load(corrected(), List.of(original)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(LAW_CHANGED);
    }

    /**
     * The first law check: the category versions in force on the date must be exactly the ones in the snapshot. A late
     * government notice (a new EPF version back-dated over the day), or a category that applies to the day now but
     * didn't when it was paid, is refused before any saved statutory line is read.
     */
    @Test
    void aSnapshotPaidUnderOtherStatutoryVersions_isRefusedAsALawChange_beforeAnyLineIsRead() {
        givenTheDaysTermsAndLaw();
        StatutoryVersionUsed epfBeforeTheNotice = new StatutoryVersionUsed(EPF, "EPF", "EPF",
                id("EPF version before the notice"), LocalDate.of(2025, 4, 1));
        List<List<StatutoryVersionUsed>> paidUnder = List.of(
                List.of(epfBeforeTheNotice, VERSIONS.get(1)),
                List.of(VERSIONS.get(0)));

        for (List<StatutoryVersionUsed> versions : paidUnder) {
            PayrollCredit original = dayCredit(snapshotJson(snapshot(versions)));
            assertThatThrownBy(() -> loader.load(corrected(), List.of(original)))
                    .as("paid under %s", versions)
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage(LAW_CHANGED);
        }
        verifyNoInteractions(statutoryLines);
    }

    // =================================================================================================================
    // The pay terms changed after the day was paid
    // =================================================================================================================

    /**
     * Every original must have been paid under the lock period and Pay Structure version the day has now: under other
     * terms its re-run would price the day differently. Another lock period, another version, a day whose overtime
     * credit was paid under another lock period than its day credit, or no locked terms on the date at all: each is
     * refused before the statutory law is read.
     */
    @Test
    void payTermsOtherThanTheOnesTheDayWasPaidUnder_orNone_areRefused_beforeTheLawIsRead() {
        PayrollCredit original = dayCredit(snapshotJson(snapshot(VERSIONS)));

        givenLockedTerms(new LockedTerms(id("a later lock period"), PAY_STRUCTURE_VERSION, 1, SPEC, List.of(),
                COMPANY_VALUES));
        assertThatThrownBy(() -> loader.load(corrected(), List.of(original)))
                .as("another lock period")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(TERMS_CHANGED);

        givenLockedTerms(new LockedTerms(VACANCY_PAY_STRUCTURE, id("a later pay structure version"), 2, SPEC,
                List.of(), COMPANY_VALUES));
        assertThatThrownBy(() -> loader.load(corrected(), List.of(original)))
                .as("another Pay Structure version")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(TERMS_CHANGED);

        givenLockedTerms(TERMS);
        PayrollCredit overtime = credit(id("overtime credit"), CreditType.OVERTIME, id("an earlier lock period"),
                PAY_STRUCTURE_VERSION, snapshotJson(snapshot(VERSIONS)));
        assertThatThrownBy(() -> loader.load(corrected(), List.of(original, overtime)))
                .as("one of the day's credits under another lock period")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(TERMS_CHANGED);

        when(payRules.lockedTerms(VACANCY, PayStructureType.DAILY, DATE)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> loader.load(corrected(), List.of(original)))
                .as("no locked terms on the date")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(TERMS_CHANGED);

        verify(payRules, never()).law(any(), any(), any());
        verifyNoInteractions(statutoryLines);
    }

    // =================================================================================================================
    // A snapshot that can't give the original's inputs back
    // =================================================================================================================

    /**
     * A snapshot the loader can't read (cut off, or not JSON at all) can't give back the inputs the credit was worked
     * out from: refused as a credit that can't be worked out again exactly (TR-CC-03), before any saved statutory line
     * is read.
     */
    @Test
    void aSnapshotThatCantBeRead_isRefusedAsNotWorkedOutAgainExactly() {
        givenTheDaysTermsAndLaw();
        String whole = snapshotJson(snapshot(VERSIONS));

        for (String unreadable : List.of(whole.substring(0, whole.length() / 2), "not a snapshot")) {
            PayrollCredit original = dayCredit(unreadable);
            assertThatThrownBy(() -> loader.load(corrected(), List.of(original)))
                    .as("the snapshot %s", unreadable)
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage(CANT_REPRODUCE);
        }
        verifyNoInteractions(statutoryLines);
    }

    /**
     * A snapshot without one of the parts a re-run needs (one of an older shape, say): its settings, its facts, its
     * statutory versions or its eligibility decisions, or none of them ({@code {}}). Refused the same way.
     */
    @Test
    void aSnapshotWithoutItsSettingsFactsStatutoryVersionsOrEligibility_isRefusedAsNotWorkedOutAgainExactly() {
        givenTheDaysTermsAndLaw();
        CreditSnapshot whole = snapshot(VERSIONS);
        List<String> incomplete = List.of(
                snapshotJson(new CreditSnapshot(null, whole.monthDays(), whole.facts(), whole.statutoryVersions(),
                        whole.eligibility(), whole.structureNotes())),
                snapshotJson(new CreditSnapshot(whole.settings(), whole.monthDays(), null, whole.statutoryVersions(),
                        whole.eligibility(), whole.structureNotes())),
                snapshotJson(new CreditSnapshot(whole.settings(), whole.monthDays(), whole.facts(), null,
                        whole.eligibility(), whole.structureNotes())),
                snapshotJson(new CreditSnapshot(whole.settings(), whole.monthDays(), whole.facts(),
                        whole.statutoryVersions(), null, whole.structureNotes())),
                "{}");

        for (String snapshot : incomplete) {
            PayrollCredit original = dayCredit(snapshot);
            assertThatThrownBy(() -> loader.load(corrected(), List.of(original)))
                    .as("the snapshot %s", snapshot)
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage(CANT_REPRODUCE);
        }
        verifyNoInteractions(statutoryLines);
    }

    // =================================================================================================================
    // Fixtures
    // =================================================================================================================

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("credit-replay-loader-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static StatutoryLaw.Row lawRow(UUID componentId, String name, PaidBy paidBy, String rate, String ceiling) {
        return new StatutoryLaw.Row(componentId, name, paidBy, true, new BigDecimal(rate),
                ceiling == null ? null : new BigDecimal(ceiling), null, null);
    }

    /** The vacancy's locked terms and the statutory law on the date, as {@link PayRulesReader} reads them. */
    private void givenTheDaysTermsAndLaw() {
        givenLockedTerms(TERMS);
        when(payRules.law(SPEC, DESIGNATION, DATE)).thenReturn(LAW_OF_THE_DAY);
    }

    private void givenLockedTerms(LockedTerms terms) {
        when(payRules.lockedTerms(VACANCY, PayStructureType.DAILY, DATE)).thenReturn(Optional.of(terms));
    }

    /**
     * The corrected day as attendance sends it: the whole shift (09:00 to 18:00, an unpaid hour of lunch) at the
     * vacancy's rate today, ₹800 a day, raised after the day was paid at ₹700.
     */
    private static PayrollIngestionRequest corrected() {
        Instant in = DATE.atTime(9, 0).toInstant(IST);
        PayrollIngestionRequest.Day day = new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, false, ATTENDANCE, in,
                in.plusSeconds(540 * 60L), null, null, 540, false);
        return new PayrollIngestionRequest(APPLICATION, VACANCY, WORKER, COMPANY, DESIGNATION, ADDRESS,
                PayStructureType.DAILY, new BigDecimal("800"),
                new PayrollIngestionRequest.Shift(LocalTime.of(9, 0), LocalTime.of(18, 0), 60, false), true,
                PayrollIngestionRequest.Trial.NONE, day);
    }

    /**
     * The original's snapshot as the credit writer saves it: the Payroll Settings and month days it read, its facts
     * (₹700 a day, 8 paid hours, half the shift present (270 minutes), a night shift, minimum wage ₹283, age 36, ₹600
     * of Employee PF already in the month), the category versions it was paid under, its eligibility decisions and the
     * rule-checker note of the time.
     */
    private static CreditSnapshot snapshot(List<StatutoryVersionUsed> versions) {
        CreditSnapshot.Facts facts = new CreditSnapshot.Facts(new BigDecimal("700"), new BigDecimal("8"), null, 30, 1,
                true, new BigDecimal("283"), 36, false, null, Map.of(EMPLOYEE_PF, new BigDecimal("600")), false, true,
                true, 270, new BigDecimal("0.5"));
        return new CreditSnapshot(EngineFixtures.settings(), MonthDays.CALENDAR, facts, versions, DECISIONS,
                List.of("The rule-checker note when the day was paid"));
    }

    /** The snapshot as JSON, written as the credit writer writes it. */
    private String snapshotJson(CreditSnapshot snapshot) {
        return json.writeValueAsString(snapshot);
    }

    /** The day's saved DAY credit, paid under the day's lock period and Pay Structure version, with this snapshot. */
    private static PayrollCredit dayCredit(String snapshotJson) {
        return credit(ORIGINAL, CreditType.DAY, VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION, snapshotJson);
    }

    /** A saved original Daily credit of {@link #DATE} (RELEASED at once), paid under these terms. */
    private static PayrollCredit credit(UUID id, CreditType type, UUID vacancyPayStructureId,
                                        UUID payStructureVersionId, String snapshotJson) {
        PayrollCredit credit = new PayrollCredit(new PayrollCredit.Draft(APPLICATION, WORKER, COMPANY, ATTENDANCE, DATE,
                NOVEMBER, type, false, vacancyPayStructureId, payStructureVersionId, MINIMUM_WAGE_RATE, snapshotJson,
                new BigDecimal("350"), new BigDecimal("42"), new BigDecimal("12.845"), BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, false, type == CreditType.OVERTIME ? 90 : null,
                PayStructureType.DAILY, false, false, false, CREDITED_AT));
        ReflectionTestUtils.setField(credit, "id", id);
        return credit;
    }

    /** A statutory line the credit writer saved for the original, on this rate row. */
    private static PayrollCreditStatutory statutoryLine(UUID componentId, PaidBy paidBy, String amount,
                                                        UUID rateId) {
        return new PayrollCreditStatutory(ORIGINAL, componentId, rateId, paidBy, new BigDecimal("350"),
                new BigDecimal(amount), null);
    }
}
