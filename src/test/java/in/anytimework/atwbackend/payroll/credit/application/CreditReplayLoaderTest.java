package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote.StatutoryVersionUsed;
import in.anytimework.atwbackend.payroll.credit.application.CreditReplayLoader.ReplayRules;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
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
import java.util.stream.Collectors;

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
 * steps 2a-1 and 2a-3). A correction is measured against the original's own calculation, so the loader hands out the
 * day's rules only while the day's pay terms are the ones its credits were paid under and each credit's snapshot still
 * gives back the inputs it was worked out from. Each original is re-run under the statutory law its snapshot names, and
 * the corrected facts are priced under the law the day was last priced under: the latest correction's versions, which
 * an arrears correction moved to a late government notice (plan §18 AT-1, AT-7). Versions a correction can't follow (a
 * category started or stopped applying) are refused.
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
    private static final String LAW_CHANGED = "The statutory rules for 10-Nov-2026 changed after the day was paid in a"
            + " way a correction can't follow (a category started or stopped applying), so it can't be corrected.";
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

    /**
     * The EPF version a late government notice replaced (step 2a-3): the April 2026 EPF version above is that notice,
     * saved after the day was paid and back-dated over it. Employer EPF was 3.5% before it.
     */
    private static final StatutoryVersionUsed EPF_BEFORE_THE_NOTICE = new StatutoryVersionUsed(EPF, "EPF", "EPF",
            id("EPF version before the notice"), LocalDate.of(2025, 4, 1));
    /** The versions a day paid before the notice names: the EPF version the notice replaced, and the day's ESIC. */
    private static final List<StatutoryVersionUsed> PAID_UNDER_BEFORE_THE_NOTICE = List.of(EPF_BEFORE_THE_NOTICE,
            VERSIONS.get(1));
    /** The EPF rows' rate rows in the version the notice replaced (ESIC's are the day's own). */
    private static final Map<UUID, UUID> RATE_IDS_BEFORE_THE_NOTICE = Map.of(
            EMPLOYEE_PF, id("rate Employee PF before the notice"),
            EMPLOYER_EPF, id("rate Employer EPF before the notice"),
            EMPLOYEE_ESIC, RATE_IDS.get(EMPLOYEE_ESIC),
            EMPLOYER_ESIC, RATE_IDS.get(EMPLOYER_ESIC));
    /** The law those versions make on the date: Employer EPF at 3.5%, the rest as today. */
    private static final PreparedLaw LAW_BEFORE_THE_NOTICE = new PreparedLaw(SPEC_FOR_ENGINE,
            List.of("Today's rule-checker note"), new StatutoryLaw(List.of(
            new StatutoryLaw.Category(EPF, "EPF", "EPF", true, true, true, EligibilityRule.EVERYONE,
                    EligibilityPeriod.MONTH, List.of(
                    lawRow(EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, "12", "15000"),
                    lawRow(EMPLOYER_EPF, "Employer EPF", PaidBy.COMPANY, "3.5", null))),
            LAW.categories().get(1))), List.of(), RATE_IDS_BEFORE_THE_NOTICE, PAID_UNDER_BEFORE_THE_NOTICE);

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

        ReplayRules rules = loader.load(corrected(), List.of(original), Map.of());

        assertThat(rules.terms()).isSameAs(TERMS);
        assertThat(rules.originalLaw(original)).isSameAs(LAW_OF_THE_DAY);
        assertThat(rules.targetLaw(original)).isSameAs(LAW_OF_THE_DAY);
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
     * The line check: the snapshot names the day's category versions, but a saved statutory line names another rate
     * row than the law of those versions has for its row. Re-running the credit under the versions it names wouldn't
     * give back what it saved, so it is refused as a credit that can't be worked out again exactly (TR-CC-03).
     * Since step 2a-3 a late notice is no longer a reason to refuse (plan §18 AT-7): only the versions the credit
     * names count.
     */
    @Test
    void aSavedStatutoryLineOnAnotherRateRowThanItsOwnVersions_isRefusedAsNotWorkedOutAgainExactly() {
        givenTheDaysTermsAndLaw();
        when(statutoryLines.findByPayrollCreditIdIn(Set.of(ORIGINAL))).thenReturn(List.of(
                statutoryLine(EMPLOYEE_PF, PaidBy.WORKER, "42", RATE_IDS.get(EMPLOYEE_PF)),
                statutoryLine(EMPLOYER_EPF, PaidBy.COMPANY, "12.845", id("an earlier rate row of Employer EPF"))));
        PayrollCredit original = dayCredit(snapshotJson(snapshot(VERSIONS)));

        assertThatThrownBy(() -> loader.load(corrected(), List.of(original), Map.of()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(CANT_REPRODUCE);
    }

    /**
     * Versions a correction can't follow (plan §18 AT-7): the snapshot's versions aren't the date's own, and
     * {@link PayRulesReader#lawOfVersions} finds that the categories that apply under them now aren't exactly theirs:
     * ESIC applies to the day now but wasn't among the versions it was paid under, or a category it was paid under
     * (LWF) no longer applies. Refused as a law change before any saved statutory line is read.
     */
    @Test
    void aSnapshotPaidUnderVersionsACorrectionCantFollow_isRefusedAsALawChange_beforeAnyLineIsRead() {
        givenTheDaysTermsAndLaw();
        StatutoryVersionUsed lwf = new StatutoryVersionUsed(id("category LWF"), "LWF", "LWF",
                id("LWF version of April 2026"), FIRST_OF_APRIL);
        List<List<StatutoryVersionUsed>> paidUnder = List.of(
                List.of(VERSIONS.get(0)),
                List.of(VERSIONS.get(0), VERSIONS.get(1), lwf));

        for (List<StatutoryVersionUsed> versions : paidUnder) {
            when(payRules.lawOfVersions(SPEC, DESIGNATION, DATE, versionIds(versions))).thenReturn(Optional.empty());
            PayrollCredit original = dayCredit(snapshotJson(snapshot(versions)));
            assertThatThrownBy(() -> loader.load(corrected(), List.of(original), Map.of()))
                    .as("paid under %s", versions)
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage(LAW_CHANGED);
            verify(payRules).lawOfVersions(SPEC, DESIGNATION, DATE, versionIds(versions));
        }
        verifyNoInteractions(statutoryLines);
    }

    /**
     * A late government notice replaced the EPF version the day was paid under, and no arrears were posted for the day
     * yet (plan §18 AT-1, AT-7, step 2a-3). The original is re-run under the law of the versions it was paid under
     * (read once with {@link PayRulesReader#lawOfVersions}), its saved lines name that law's rate rows, and the
     * corrected facts are priced under the same law, so a correction measures the corrected facts alone; the
     * correction saves the same versions again. The law in force on the date today serves neither.
     */
    @Test
    void aDayPaidBeforeALateNotice_withoutArrears_isReplayedAndCorrectedUnderTheVersionsItWasPaidUnder() {
        givenTheDaysTermsAndLaw();
        givenTheLawBeforeTheNotice();
        when(statutoryLines.findByPayrollCreditIdIn(Set.of(ORIGINAL))).thenReturn(linesBeforeTheNotice());
        PayrollCredit original = dayCredit(snapshotJson(snapshot(PAID_UNDER_BEFORE_THE_NOTICE)));

        ReplayRules rules = loader.load(corrected(), List.of(original), Map.of());

        assertThat(rules.originalLaw(original)).isSameAs(LAW_BEFORE_THE_NOTICE);
        assertThat(rules.targetLaw(original)).isSameAs(LAW_BEFORE_THE_NOTICE);
        assertThat(rules.statutoryVersions(original)).isEqualTo(PAID_UNDER_BEFORE_THE_NOTICE);
        assertThat(rules.rateIdOf(original, EMPLOYER_EPF)).isEqualTo(RATE_IDS_BEFORE_THE_NOTICE.get(EMPLOYER_EPF));
        assertThat(rules.originalRateIdOf(original, EMPLOYER_EPF))
                .isEqualTo(RATE_IDS_BEFORE_THE_NOTICE.get(EMPLOYER_EPF));
        assertThat(rules.originalInput(original).law()).isSameAs(LAW_BEFORE_THE_NOTICE.law());
        assertThat(rules.correctedInput(original, corrected()).law()).isSameAs(LAW_BEFORE_THE_NOTICE.law());
        verify(payRules).lawOfVersions(SPEC, DESIGNATION, DATE, versionIds(PAID_UNDER_BEFORE_THE_NOTICE));
    }

    /**
     * After the notice's arrears were posted for the day (plan §18 AT-1, AT-7), the day was last priced under the
     * versions its arrears correction saved, the notice's in place of the one it replaced. The original is still re-run
     * under the versions it was paid under (its lines are checked against their rate rows), while the corrected facts
     * are priced under the notice's law: a correction line names the notice's rate row, and the correction saves the
     * notice's versions again, so a fact correction after arrears is never refused for the notice (P5).
     */
    @Test
    void afterArrears_theCorrectedFactsArePricedUnderTheLawTheDayWasLastPricedUnder() {
        givenTheDaysTermsAndLaw();
        givenTheLawBeforeTheNotice();
        when(statutoryLines.findByPayrollCreditIdIn(Set.of(ORIGINAL))).thenReturn(linesBeforeTheNotice());
        PayrollCredit original = dayCredit(snapshotJson(snapshot(PAID_UNDER_BEFORE_THE_NOTICE)));
        PayrollCredit arrears = correctionOf(original, id("the notice's arrears correction"),
                Instant.parse("2026-12-20T10:00:00Z"), correctionSnapshotJson(VERSIONS));

        ReplayRules rules = loader.load(corrected(), List.of(original), Map.of(ORIGINAL, List.of(arrears)));

        assertThat(rules.originalLaw(original)).isSameAs(LAW_BEFORE_THE_NOTICE);
        assertThat(rules.targetLaw(original)).isSameAs(LAW_OF_THE_DAY);
        assertThat(rules.statutoryVersions(original)).isEqualTo(VERSIONS);
        assertThat(rules.rateIdOf(original, EMPLOYER_EPF)).isEqualTo(RATE_IDS.get(EMPLOYER_EPF));
        assertThat(rules.originalRateIdOf(original, EMPLOYER_EPF))
                .isEqualTo(RATE_IDS_BEFORE_THE_NOTICE.get(EMPLOYER_EPF));
        assertThat(rules.originalInput(original).law()).isSameAs(LAW_BEFORE_THE_NOTICE.law());
        assertThat(rules.correctedInput(original, corrected()).law()).isSameAs(LAW);
    }

    /**
     * The versions a day was last priced under (plan §18 AT-1) are those of its most recent correction that isn't
     * forfeited, by when it was posted and then by id (as text); a forfeited one, though posted later, moves nothing;
     * with no correction they are the original's own.
     */
    @Test
    void theLastPricedVersions_areTheMostRecentCorrectionsThatIsntForfeited_elseTheOriginalsOwn() {
        PayrollCredit original = dayCredit(snapshotJson(snapshot(PAID_UNDER_BEFORE_THE_NOTICE)));
        Instant dec1 = Instant.parse("2026-12-01T10:00:00Z");
        Instant dec20 = Instant.parse("2026-12-20T10:00:00Z");
        PayrollCredit factCorrection = correctionOf(original, id("a fact correction"), dec1,
                correctionSnapshotJson(PAID_UNDER_BEFORE_THE_NOTICE));
        PayrollCredit arrears = correctionOf(original, id("the notice's arrears"), dec20,
                correctionSnapshotJson(VERSIONS));
        PayrollCredit forfeited = correctionOf(original, id("a forfeited correction"),
                Instant.parse("2026-12-22T10:00:00Z"), correctionSnapshotJson(PAID_UNDER_BEFORE_THE_NOTICE));
        ReflectionTestUtils.setField(forfeited, "status", PayrollCreditStatus.FORFEITED);

        assertThat(CreditReplayLoader.lastPricedVersions(json, original, PAID_UNDER_BEFORE_THE_NOTICE, List.of()))
                .as("no correction").isEqualTo(PAID_UNDER_BEFORE_THE_NOTICE);
        assertThat(CreditReplayLoader.lastPricedVersions(json, original, PAID_UNDER_BEFORE_THE_NOTICE,
                List.of(forfeited, arrears, factCorrection))).as("the arrears, posted last of the two")
                .isEqualTo(VERSIONS);
        assertThat(CreditReplayLoader.lastPricedVersions(json, original, PAID_UNDER_BEFORE_THE_NOTICE,
                List.of(forfeited))).as("only a forfeited correction").isEqualTo(PAID_UNDER_BEFORE_THE_NOTICE);

        // Posted at the same moment: the id decides, as PostgreSQL orders uuids (by their lower-case text), not as
        // UUID#compareTo does (it compares signed numbers, so it would put "8…" before "1…").
        UUID oneFirst = UUID.fromString("10000000-0000-0000-0000-000000000000");
        UUID eightFirst = UUID.fromString("80000000-0000-0000-0000-000000000000");
        assertThat(eightFirst.compareTo(oneFirst)).as("UUID order puts 8… first").isNegative();
        PayrollCredit first = correctionOf(original, oneFirst, dec20,
                correctionSnapshotJson(PAID_UNDER_BEFORE_THE_NOTICE));
        PayrollCredit second = correctionOf(original, eightFirst, dec20, correctionSnapshotJson(VERSIONS));
        for (List<PayrollCredit> chain : List.of(List.of(first, second), List.of(second, first))) {
            assertThat(CreditReplayLoader.lastPricedVersions(json, original, PAID_UNDER_BEFORE_THE_NOTICE, chain))
                    .as("the higher id of two posted together, whatever the order they come in")
                    .isEqualTo(VERSIONS);
        }
    }

    /**
     * The most recent correction's snapshot can't be read, or names no statutory versions: what was posted for the day
     * can no longer be explained, so the original can't be corrected again (refused as not worked out again exactly,
     * before any saved statutory line is read).
     */
    @Test
    void aLatestCorrectionWhoseSnapshotCantBeReadOrNamesNoVersions_isRefusedAsNotWorkedOutAgainExactly() {
        givenTheDaysTermsAndLaw();
        PayrollCredit original = dayCredit(snapshotJson(snapshot(VERSIONS)));
        Instant postedAt = Instant.parse("2026-12-20T10:00:00Z");

        for (String snapshot : List.of("not a snapshot", correctionSnapshotJson(null))) {
            PayrollCredit correction = correctionOf(original, id("a correction"), postedAt, snapshot);
            assertThatThrownBy(() -> loader.load(corrected(), List.of(original), Map.of(ORIGINAL, List.of(correction))))
                    .as("the correction's snapshot %s", snapshot)
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage(CANT_REPRODUCE);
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
        assertThatThrownBy(() -> loader.load(corrected(), List.of(original), Map.of()))
                .as("another lock period")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(TERMS_CHANGED);

        givenLockedTerms(new LockedTerms(VACANCY_PAY_STRUCTURE, id("a later pay structure version"), 2, SPEC,
                List.of(), COMPANY_VALUES));
        assertThatThrownBy(() -> loader.load(corrected(), List.of(original), Map.of()))
                .as("another Pay Structure version")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(TERMS_CHANGED);

        givenLockedTerms(TERMS);
        PayrollCredit overtime = credit(id("overtime credit"), CreditType.OVERTIME, id("an earlier lock period"),
                PAY_STRUCTURE_VERSION, snapshotJson(snapshot(VERSIONS)));
        assertThatThrownBy(() -> loader.load(corrected(), List.of(original, overtime), Map.of()))
                .as("one of the day's credits under another lock period")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(TERMS_CHANGED);

        when(payRules.lockedTerms(VACANCY, PayStructureType.DAILY, DATE)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> loader.load(corrected(), List.of(original), Map.of()))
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
            assertThatThrownBy(() -> loader.load(corrected(), List.of(original), Map.of()))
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
            assertThatThrownBy(() -> loader.load(corrected(), List.of(original), Map.of()))
                    .as("the snapshot %s", snapshot)
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage(CANT_REPRODUCE);
        }
        verifyNoInteractions(statutoryLines);
    }

    // =================================================================================================================
    // A festival credit (step 2f): replayed at the multiplier it was paid at
    // =================================================================================================================

    /**
     * A Festival Work credit pins its festival's multiplier in its snapshot (plan §18 AY-3); both re-runs use it in
     * place of the terms' Festival Pay value, so a correction works the festival out at what it was paid at.
     */
    @Test
    void aFestivalWorkCredit_isReplayedAtThePinnedMultiplier_onBothRuns() {
        givenTheDaysTermsAndLaw();
        when(statutoryLines.findByPayrollCreditIdIn(Set.of(ORIGINAL))).thenReturn(List.of(
                statutoryLine(EMPLOYEE_PF, PaidBy.WORKER, "42", RATE_IDS.get(EMPLOYEE_PF)),
                statutoryLine(EMPLOYER_EPF, PaidBy.COMPANY, "12.845", RATE_IDS.get(EMPLOYER_EPF))));
        UUID festivalPay = id("Festival Pay");
        CreditSnapshot plain = snapshot(VERSIONS);
        CreditSnapshot pinned = new CreditSnapshot(plain.settings(), plain.monthDays(), plain.facts(),
                plain.statutoryVersions(), plain.eligibility(), plain.structureNotes(),
                new CreditSnapshot.Festival(id("festival"), "Diwali", new BigDecimal("2.5"), festivalPay));
        PayrollCredit original = credit(ORIGINAL, CreditType.FESTIVAL_WORK, VACANCY_PAY_STRUCTURE,
                PAY_STRUCTURE_VERSION, snapshotJson(pinned));

        ReplayRules rules = loader.load(corrected(), List.of(original), Map.of());

        Map<UUID, BigDecimal> expected = new java.util.HashMap<>(COMPANY_VALUES);
        expected.put(festivalPay, new BigDecimal("2.5"));
        assertThat(rules.originalInput(original).companyValues()).isEqualTo(expected);
        assertThat(rules.correctedInput(original, corrected()).companyValues()).isEqualTo(expected);
    }

    /** A Festival Work credit whose snapshot lost its festival can't be worked out again, so it isn't corrected. */
    @Test
    void aFestivalWorkCreditWithoutItsPinnedFestival_isRefusedAsNotWorkedOutAgainExactly() {
        givenTheDaysTermsAndLaw();
        when(statutoryLines.findByPayrollCreditIdIn(Set.of(ORIGINAL))).thenReturn(List.of(
                statutoryLine(EMPLOYEE_PF, PaidBy.WORKER, "42", RATE_IDS.get(EMPLOYEE_PF)),
                statutoryLine(EMPLOYER_EPF, PaidBy.COMPANY, "12.845", RATE_IDS.get(EMPLOYER_EPF))));
        PayrollCredit original = credit(ORIGINAL, CreditType.FESTIVAL_WORK, VACANCY_PAY_STRUCTURE,
                PAY_STRUCTURE_VERSION, snapshotJson(snapshot(VERSIONS)));

        ReplayRules rules = loader.load(corrected(), List.of(original), Map.of());

        assertThatThrownBy(() -> rules.originalInput(original)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("can't be worked out again exactly");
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

    /** The law of the versions a day paid before the notice names, as {@link PayRulesReader#lawOfVersions} reads it. */
    private void givenTheLawBeforeTheNotice() {
        when(payRules.lawOfVersions(SPEC, DESIGNATION, DATE, versionIds(PAID_UNDER_BEFORE_THE_NOTICE)))
                .thenReturn(Optional.of(LAW_BEFORE_THE_NOTICE));
    }

    /** The original's EPF lines as the credit writer saved them before the notice: on that version's rate rows. */
    private static List<PayrollCreditStatutory> linesBeforeTheNotice() {
        return List.of(
                statutoryLine(EMPLOYEE_PF, PaidBy.WORKER, "42", RATE_IDS_BEFORE_THE_NOTICE.get(EMPLOYEE_PF)),
                statutoryLine(EMPLOYER_EPF, PaidBy.COMPANY, "12.25", RATE_IDS_BEFORE_THE_NOTICE.get(EMPLOYER_EPF)));
    }

    private static Set<UUID> versionIds(List<StatutoryVersionUsed> versions) {
        return versions.stream().map(StatutoryVersionUsed::versionId).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * A correction of {@code original} posted at {@code postedAt} with this snapshot (JSON), e.g. a late notice's
     * arrears correction, which saves the versions the day is priced under once it is posted.
     */
    private static PayrollCredit correctionOf(PayrollCredit original, UUID creditId, Instant postedAt,
                                              String snapshotJson) {
        PayrollCredit correction = PayrollCredit.correction(original, id("header of " + creditId), NOVEMBER,
                new PayrollCredit.CorrectionAmounts(BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.595"),
                        BigDecimal.ZERO, BigDecimal.ZERO, false), snapshotJson, false, false, postedAt);
        ReflectionTestUtils.setField(correction, "id", creditId);
        ReflectionTestUtils.setField(correction, "createdAt", postedAt);
        return correction;
    }

    /** An arrears correction's snapshot as the correction engine writes it, priced under {@code versions}. */
    private String correctionSnapshotJson(List<StatutoryVersionUsed> versions) {
        return json.writeValueAsString(CorrectionSnapshot.forArrears(ORIGINAL, versions, Map.of(), Map.of()));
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
