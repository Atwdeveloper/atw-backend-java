package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview.CreditCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.credit.CorrectionPostings.Credited;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CorrectionRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.LineSums;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.StatutoryLine;
import in.anytimework.atwbackend.payroll.credit.LateNoticeWindow.ArrearsHeader;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.LockedTerms;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.PreparedLaw;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.PAID_HOURS;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.credit.LateNoticeWindow.CATEGORY_CODE;
import static in.anytimework.atwbackend.payroll.credit.LateNoticeWindow.EMPLOYEE_ESIC;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Step 2a-3 end to end on the local {@code atw_test} Postgres (plan §18 AT-1, AT-7; build brief §6, P5): a credited day
 * whose statutory rules a late government notice changed can still have its attendance corrected. Each original credit
 * is worked out again under the law it was paid under (the versions its own snapshot names: the reproduce guard), and
 * the corrected facts are priced under the law the day was last priced under (the versions the day's most recent
 * correction saved, an arrears correction's naming the notice), on that law's rate rows; the correction saves those
 * versions, so the day's next correction and the next notice start from them.
 *
 * <ul>
 *   <li>After the notice's arrears: the correction is priced at the notice's rate, on its rate rows, and saves its
 *       version.</li>
 *   <li>Before the notice's arrears (the notice saved, its arrears pass held back by the assignment's lock): the
 *       correction is priced under the old law, on its rate rows, although the notice is the day's law; the arrears
 *       then follow on the corrected base.</li>
 *   <li>With no notice: a correction is priced exactly as before step 2a-3.</li>
 *   <li>A day whose credits were priced under different versions (the day's own credit before the notice, its
 *       overtime credited after it) is corrected, each credit worked out again under its own law.</li>
 *   <li>{@link PayRulesReader#lawOfVersions}, which builds the law that given versions make on a date.</li>
 * </ul>
 *
 * <p><b>Isolation.</b> The statutory law is one law for every test sharing {@code atw_test}, and a version can't be
 * cancelled once its date has passed, so each test keeps what it saves to a week of its own with
 * {@link LateNoticeWindow} (the steps are described there): before the test it picks a week with no credit and no ESIC
 * change from February 2026 (X, its Monday, is the day every test here credits; every assignment is made after the
 * week is picked); a test bounds its notice with an unchanged version from X + 7 before saving it, and waits for each
 * version's after-commit arrears pass; after the test, passed or not, the test's rows are deleted, then everything that
 * references its versions and the versions, and X's law is checked to be the one before the test again. Not
 * {@code @Transactional}: the services commit, each arrears day in a transaction of its own.</p>
 *
 * <p><b>How the expected amounts are found.</b> Never hardcoded: the target comes from the engine through the fixture's
 * preview (the law in force on X when it is read: the notice once it is saved, so a target under the old law is read
 * before), and what is posted from the saved lines. Each test credits one day, X, the worker's first of the month, so
 * the day's own credit saved month totals of zero, exactly what the preview assumes.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LateNoticeFactCorrectionIntegrationTest {

    /** The notice's Employee ESIC rate (the seed's is 0.75%). */
    private static final String NOTICE_EMPLOYEE_ESIC_RATE = "1.00";
    private static final String NOTICE_REASON = "Late notice fact-correction integration test";
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    private static final LocalTime ONE_PM = LocalTime.of(13, 0);
    private static final LocalTime SEVEN_PM = LocalTime.of(19, 0);
    /**
     * A correction's line after arrears is three amounts stored at 6 decimals (the target less the original less the
     * arrears), each rounded once, so it can differ from base difference × rate by up to 1.5 millionths of a rupee.
     */
    private static final BigDecimal STORED_ROUNDING = new BigDecimal("0.000002");
    private static final Pattern SHA_256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private StatutoryService statutory;
    @Autowired
    private PayRulesReader payRules;
    @Autowired
    private PayrollCreditRepository credits;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    private CorrectionPostings postings;
    private TransactionTemplate tx;
    private TransactionTemplate readOnly;
    private LateNoticeWindow window;

    /** The window's first day (a Monday): the notice's date, and the day every test credits. */
    private LocalDate x;
    /** ESIC's version in force on {@link #x} when the test started (V68's seed: Employee ESIC 0.75%). */
    private StatutoryVersionView seedEsic;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        postings = new CorrectionPostings(fx, context);
        tx = new TransactionTemplate(transactionManager);
        readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
    }

    @BeforeEach
    void openAWeekOfItsOwn() {
        window = new LateNoticeWindow(context);
        x = window.open();
        seedEsic = esicOn(x).inForce();
    }

    /**
     * The arrears passes first (they may still be posting), then the test's credits and headers, then the versions it
     * saved with whatever still points at them; each step runs even when an earlier one failed.
     */
    @AfterEach
    void deleteTheTestsRowsAndItsStatutoryVersions() {
        try {
            window.awaitPasses();
        } finally {
            try {
                fx.cleanUp();
            } finally {
                window.close();
            }
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ============================================================================================== P5: corrections

    /**
     * A Daily day credited 09:00-13:00 under the seed (Employee ESIC 0.75%); a late notice raises Employee ESIC to 1%
     * from that day, and its arrears are posted (0.25% of the morning's base, on the notice's rate row); then the
     * check-out is corrected to 18:00. The correction isn't refused: it posts the whole day under the notice less what
     * is posted (the morning and its arrears), so Employee ESIC changes by the base difference at 1%, and its base by
     * the afternoon's wages only (the arrears added none). Its ESIC lines name the notice's rate rows and the other
     * rows the original's, and it saves the notice's version as one it was priced under.
     */
    @Test
    void aCorrectionAfterTheNoticesArrears_isPricedAtTheNoticesRate_onItsRateRows_andSavesItsVersion() {
        Assignment a = daily(false);
        Credited day = postings.credit(a, x, ONE_PM);
        CreditRow original = day.only();
        List<StatutoryLine> originalLines = fx.statutoryLines(original.id());
        Map<UUID, UUID> originalRates = rateRows(original.id());
        assertThat(originalRates).as("paid on the seed's ESIC rate rows").containsAllEntriesOf(rateIdsOf(seedEsic));

        window.bound();
        StatutoryVersionView notice = saveNotice();
        awaitTheArrears(notice.id());

        CorrectionRow arrears = onlyArrears(a, notice.id());
        assertThat(arrears.correctsCreditId()).isEqualTo(original.id());
        BigDecimal morningBase = lineOf(originalLines, employeeEsic()).base();
        StatutoryLine arrearsLine = onlyStatutoryLine(arrears.credit().id());
        assertThat(arrearsLine.componentId()).isEqualTo(employeeEsic());
        assertThat(arrearsLine.lineKind()).isEqualTo("ARREARS");
        assertThat(arrearsLine.base()).as("arrears add no wages").isEqualByComparingTo(ZERO);
        assertThat(arrearsLine.amount()).as("0.25% of the morning's base")
                .isEqualByComparingTo(arrearsOn(morningBase, notice));
        assertThat(arrearsLine.rateId()).isEqualTo(rowNamed(notice, EMPLOYEE_ESIC).rateId());
        PayResult wholeDay = dayWorkedTo(a, SHIFT_END);

        CorrectionResult result = postings.post(CorrectionPostings.correctedTo(a, day, SHIFT_END));

        UUID correction = postings.correctionOf(a, result, original.id()).credit().id();
        assertThat(correctionStatutoryOf(correction))
                .as("CORRECTION lines: the whole day under the notice less the morning and its arrears")
                .isEqualTo(statutoryDifference(statutoryOf(wholeDay),
                        postedStatutory(List.of(original.id(), arrears.credit().id()))));
        StatutoryLine esic = lineOf(fx.statutoryLines(correction), employeeEsic());
        BigDecimal baseChange = statutoryOf(wholeDay).get(employeeEsic()).base().subtract(scaled(morningBase));
        assertThat(esic.base()).as("the afternoon's wages: the arrears added none").isEqualByComparingTo(baseChange);
        assertThat(esic.amount()).as("the base difference at the notice's 1%")
                .isCloseTo(atRate(baseChange, rowNamed(notice, EMPLOYEE_ESIC).ratePercent()), within(STORED_ROUNDING));
        assertThat(fx.credit(correction).gross()).as("the afternoon's pay: a notice changes no wages")
                .isEqualByComparingTo(LineSums.of(wholeDay).gross().subtract(original.gross()));
        assertOnRateRows(correction, withRowsOf(originalRates, notice),
                "ESIC on the notice's rate rows, every other row on the original's");
        assertThat(rateRows(correction)).containsEntry(employeeEsic(), rowNamed(notice, EMPLOYEE_ESIC).rateId());
        assertThat(window.versionInSnapshot(correction)).as("priced under the notice").isEqualTo(notice.id());
        assertThat(fx.statutoryLines(original.id())).as("a saved credit is never changed").isEqualTo(originalLines);
    }

    /**
     * The same morning corrected to a whole day while the notice is already the day's law but its arrears aren't
     * posted yet. The test holds the assignment's lock (the one each arrears day is posted under), saves the notice in
     * a transaction of its own, so its after-commit arrears pass waits for the lock, and corrects the day inside the
     * lock's transaction. The day was last priced under the seed (no arrears yet), so the correction is worked out
     * under the seed's law though the notice is in force: the whole day at 0.75% less the morning, on the original's
     * rate rows, saving the seed's version. Once the lock is let go, the arrears follow on the corrected base: 0.25% of
     * the whole day's base (the morning's and the correction's lines together), on the notice's rate row.
     */
    @Test
    void aCorrectionBeforeTheNoticesArrears_isPricedUnderTheOldLaw_andTheArrearsFollowOnTheCorrectedBase() {
        Assignment a = daily(false);
        Credited day = postings.credit(a, x, ONE_PM);
        CreditRow original = day.only();
        Map<UUID, UUID> originalRates = rateRows(original.id());
        PayResult wholeDayUnderTheSeed = dayWorkedTo(a, SHIFT_END);
        window.bound();
        PayrollIngestionRequest corrected = CorrectionPostings.correctedTo(a, day, SHIFT_END);
        // The checker the posting names is made on first use: make it now, committed, and not inside the transaction
        // below (as PayrollCorrectionConcurrencyIntegrationTest does).
        fx.approverId();
        TransactionTemplate ownTransaction = new TransactionTemplate(transactionManager);
        ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        AtomicReference<StatutoryVersionView> saved = new AtomicReference<>();

        CorrectionResult result = tx.execute(status -> {
            // The lock first, then the notice (its save takes the statutory lock in a transaction of its own).
            credits.lockAssignment(assignmentLockKey(a));
            saved.set(ownTransaction.execute(own -> saveNotice()));
            assertThat(esicOn(x).inForce().id()).as("the notice is the day's law while the day is corrected")
                    .isEqualTo(saved.get().id());
            assertThat(window.headers(saved.get().id())).as("its arrears wait for the assignment's lock").isEmpty();
            return postings.post(corrected);
        });
        StatutoryVersionView notice = saved.get();
        awaitTheArrears(notice.id());

        UUID correction = postings.correctionOf(a, result, original.id()).credit().id();
        assertThat(correctionStatutoryOf(correction)).as("the whole day less the morning, both under the seed's law")
                .isEqualTo(statutoryDifference(statutoryOf(wholeDayUnderTheSeed),
                        postedStatutory(List.of(original.id()))));
        assertOnRateRows(correction, originalRates, "every row on the original's rate rows: the seed's");
        assertThat(rateRows(correction)).containsEntry(employeeEsic(), rowNamed(seedEsic, EMPLOYEE_ESIC).rateId());
        assertThat(window.versionInSnapshot(correction))
                .as("priced under the version the day was last priced under: the original's, the seed")
                .isEqualTo(seedEsic.id());

        CorrectionRow arrears = onlyArrears(a, notice.id());
        assertThat(arrears.correctsCreditId()).isEqualTo(original.id());
        BigDecimal correctedBase = baseOf(List.of(original.id(), correction), employeeEsic());
        assertThat(correctedBase).as("the corrected day's base: the whole day's")
                .isEqualByComparingTo(statutoryOf(wholeDayUnderTheSeed).get(employeeEsic()).base());
        StatutoryLine arrearsLine = onlyStatutoryLine(arrears.credit().id());
        assertThat(arrearsLine.componentId()).isEqualTo(employeeEsic());
        assertThat(arrearsLine.lineKind()).isEqualTo("ARREARS");
        assertThat(arrearsLine.base()).isEqualByComparingTo(ZERO);
        assertThat(arrearsLine.amount()).as("0.25% of the corrected base")
                .isEqualByComparingTo(arrearsOn(correctedBase, notice));
        assertThat(arrearsLine.rateId()).isEqualTo(rowNamed(notice, EMPLOYEE_ESIC).rateId());
        assertThat(window.versionInSnapshot(arrears.credit().id())).as("the day is priced under the notice now")
                .isEqualTo(notice.id());
    }

    /**
     * With no late notice for the day, nothing changes from step 2a-2: the correction is the whole day less the
     * morning under the day's own law, every line on the original's rate row (the seed's), saving the original's own
     * versions, posted under the fingerprint that was reviewed; no arrears header is written.
     */
    @Test
    void withNoLateNotice_aCorrectionIsPricedUnderTheOriginalsOwnLaw_asBefore() {
        Assignment a = daily(false);
        Credited day = postings.credit(a, x, ONE_PM);
        CreditRow original = day.only();
        PayResult wholeDay = dayWorkedTo(a, SHIFT_END);

        CorrectionResult result = postings.post(CorrectionPostings.correctedTo(a, day, SHIFT_END));

        UUID correction = postings.correctionOf(a, result, original.id()).credit().id();
        assertThat(correctionStatutoryOf(correction)).as("the whole day less the morning")
                .isEqualTo(statutoryDifference(statutoryOf(wholeDay), postedStatutory(List.of(original.id()))));
        assertOnRateRows(correction, rateRows(original.id()), "every line on the original's rate row");
        assertThat(rateRows(correction)).containsEntry(employeeEsic(), rowNamed(seedEsic, EMPLOYEE_ESIC).rateId());
        assertThat(snapshotVersionIds(correction)).as("the original's own versions")
                .containsExactlyInAnyOrderElementsOf(snapshotVersionIds(original.id()));
        assertThat(result.posted().fingerprint()).as("posted under the fingerprint reviewed").matches(SHA_256_HEX)
                .isEqualTo(headerFingerprint(result.payrollCorrectionId()));
        assertThat(lateNoticeHeaders(a)).as("no arrears").isZero();
        assertThat(esicOn(x).inForce().id()).as("and still no late notice").isEqualTo(seedEsic.id());
    }

    /**
     * A day whose credits were priced under different versions: the day's own credit (09:00-18:00) under the seed, then
     * the notice and its arrears for it, then the day's approved hour of overtime credited by the normal crediting,
     * under the notice. Corrected to a 13:00 check-out with no overtime, the day isn't refused: each credit is worked
     * out again under the law it was paid under (the seed for the day's own credit, the notice for the overtime), and
     * both are priced under the notice, the law each was last priced under. The day's own credit gets the morning under
     * the notice less what is posted (with its arrears), ESIC on the notice's rate rows; the overtime is reversed in
     * full on its own rate rows.
     */
    @Test
    void aDayWhoseCreditsWerePricedUnderDifferentVersions_isCorrected_eachCreditUnderItsOwnLaw() {
        Assignment a = daily(true);
        Credited day = postings.credit(a, x, SHIFT_END, null, true, Trial.NONE);
        CreditRow dayCredit = day.only();
        window.bound();
        StatutoryVersionView notice = saveNotice();
        awaitTheArrears(notice.id());
        CorrectionRow dayArrears = onlyArrears(a, notice.id());
        assertThat(dayArrears.correctsCreditId()).isEqualTo(dayCredit.id());

        assertThat(ingestion.ingestDay(CorrectionPostings.workedTo(a, x, day.attendanceId(), SEVEN_PM, 60, true,
                Trial.NONE))).as("the normal crediting makes the overtime credit").isEqualTo(1);
        CreditRow overtime = postings.originalsOn(a, x).stream().filter(c -> c.type().equals("OVERTIME")).findFirst()
                .orElseThrow(() -> new AssertionError("No OVERTIME credit on " + x));
        assertThat(window.versionInSnapshot(dayCredit.id())).as("the day's own credit: paid under the seed")
                .isEqualTo(seedEsic.id());
        assertThat(window.versionInSnapshot(overtime.id())).as("the overtime: paid under the notice")
                .isEqualTo(notice.id());
        PayResult morning = dayWorkedTo(a, ONE_PM);

        CorrectionResult result = postings.post(CorrectionPostings.correctedTo(a, day, ONE_PM, null, true,
                Trial.NONE));

        assertThat(result.posted().corrections()).extracting(CreditCorrection::originalCreditId)
                .as("both credits corrected").containsExactlyInAnyOrder(dayCredit.id(), overtime.id());
        UUID dayCorrection = postings.correctionOf(a, result, dayCredit.id()).credit().id();
        assertThat(correctionStatutoryOf(dayCorrection))
                .as("the day's own credit: the morning under the notice less the day and its arrears")
                .isEqualTo(statutoryDifference(statutoryOf(morning),
                        postedStatutory(List.of(dayCredit.id(), dayArrears.credit().id()))));
        assertOnRateRows(dayCorrection, withRowsOf(rateRows(dayCredit.id()), notice),
                "the day's own credit: ESIC on the notice's rate rows, every other row on the original's");
        assertThat(rateRows(dayCorrection)).containsEntry(employeeEsic(), rowNamed(notice, EMPLOYEE_ESIC).rateId());
        CreditRow overtimeCorrection = postings.correctionOf(a, result, overtime.id()).credit();
        assertThat(correctionStatutoryOf(overtimeCorrection.id())).as("the overtime reversed in full")
                .isEqualTo(statutoryDifference(Map.of(), postedStatutory(List.of(overtime.id()))));
        assertOnRateRows(overtimeCorrection.id(), rateRows(overtime.id()), "the overtime: on its own rate rows");
        assertThat(overtime.gross().add(overtimeCorrection.gross())).as("the overtime's pay reversed in full")
                .isEqualByComparingTo(ZERO);
    }

    // ==================================================================================== PayRulesReader.lawOfVersions

    /**
     * {@link PayRulesReader#lawOfVersions}: the versions in force on the date give exactly {@link PayRulesReader#law}
     * (before and after a late notice); the seed's ESIC version given in place of the notice gives the law the date had
     * before the notice (its rates and rate rows, the notice's nowhere); and it is empty for a version id that doesn't
     * exist, for two versions of one category, and when a category that applies has no version given.
     */
    @Test
    void lawOfVersions_givesTheDatesOwnLaw_swapsInAnOlderVersion_andIsEmptyForVersionsThatCantMakeTheLaw() {
        Assignment a = daily(false);
        LockedTerms terms = readOnly.execute(status -> payRules.lockedTerms(a.vacancyId(), a.payType(), x))
                .orElseThrow(() -> new AssertionError("No locked pay terms on " + x));
        PreparedLaw before = lawInForce(terms, a);
        assertThat(esicVersionOf(before)).as("the seed is the day's law").isEqualTo(seedEsic.id());
        assertThat(lawOf(terms, a, versionIds(before))).as("the date's own versions give the date's law")
                .contains(before);

        window.bound();
        StatutoryVersionView notice = saveNotice();
        awaitTheArrears(notice.id());
        PreparedLaw now = lawInForce(terms, a);
        assertThat(esicVersionOf(now)).as("the notice is the day's law now").isEqualTo(notice.id());
        assertThat(lawOf(terms, a, versionIds(now))).as("the date's own versions give the date's law, notice and all")
                .contains(now);

        Set<UUID> withTheSeed = swapped(versionIds(now), notice.id(), seedEsic.id());
        PreparedLaw seedLaw = lawOf(terms, a, withTheSeed)
                .orElseThrow(() -> new AssertionError("The seed's version in place of the notice makes no law"));
        assertThat(seedLaw.versionsUsed()).as("the versions given").isEqualTo(before.versionsUsed());
        assertThat(seedLaw.rateIdByComponentId()).as("the seed's rate rows").isEqualTo(before.rateIdByComponentId())
                .containsEntry(employeeEsic(), rowNamed(seedEsic, EMPLOYEE_ESIC).rateId())
                .doesNotContainValue(rowNamed(notice, EMPLOYEE_ESIC).rateId());
        assertThat(seedLaw.law()).as("the seed's rates").isEqualTo(before.law()).isNotEqualTo(now.law());
        assertThat(seedLaw.forEngine()).as("the same Pay Structure and switches").isEqualTo(before.forEngine());
        assertThat(seedLaw.structureNotes()).isEqualTo(before.structureNotes());

        assertThat(lawOf(terms, a, swapped(withTheSeed, seedEsic.id(), UUID.randomUUID())))
                .as("a version id that doesn't exist").isEmpty();
        assertThat(lawOf(terms, a, with(versionIds(now), UUID.randomUUID())))
                .as("the date's versions and one that doesn't exist").isEmpty();
        assertThat(lawOf(terms, a, with(versionIds(now), seedEsic.id()))).as("two versions of ESIC").isEmpty();
        assertThat(lawOf(terms, a, without(versionIds(now), notice.id())))
                .as("ESIC applies, but no version of it is given").isEmpty();
    }

    // ============================================================================================ the scenarios

    /** A Daily ₹1,000 assignment for the window's week (Monday to Sunday, its week-off) for a new worker. */
    private Assignment daily(boolean overtimeAllowed) {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, DAILY_RATE, x, x.plusDays(6),
                overtimeAllowed, null, null, false);
    }

    /** What the engine says X worked 09:00 to {@code checkOut} pays (its DAY credit), under X's law when called. */
    private PayResult dayWorkedTo(Assignment a, LocalTime checkOut) {
        return fx.preview(a, CreditKind.DAY, x, PAID_HOURS, null, 1, null,
                CreditTestFixture.share(CreditTestFixture.minutesInShift(SHIFT_START, checkOut)));
    }

    /** The late notice: Employee ESIC 0.75% → 1% from X, every other row and field as the seed has them. */
    private StatutoryVersionView saveNotice() {
        return window.saveNotice(LateNoticeWindow.change(window.rows(), EMPLOYEE_ESIC,
                r -> LateNoticeWindow.rate(r, NOTICE_EMPLOYEE_ESIC_RATE)), NOTICE_REASON).version();
    }

    /** Waits for the notice's after-commit arrears pass, and checks that payroll posted all its arrears: DONE. */
    private void awaitTheArrears(UUID noticeId) {
        assertThat(window.awaitPass(noticeId)).as("the notice's arrears pass").isEqualTo("COMPLETED");
        assertThat(window.arrearsRow(noticeId)).as("payroll is done with the notice")
                .hasValueSatisfying(row -> assertThat(row.status()).isEqualTo("DONE"));
    }

    /**
     * The key of the assignment's advisory lock, as {@code PayrollCreditService.lockKey} makes it (the id's two halves
     * XORed); package-private there, so worked out again here, as {@code PayrollCorrectionConcurrencyIntegrationTest}
     * does. If the two ever differed, the notice's arrears wouldn't wait and the test would fail.
     */
    private static long assignmentLockKey(Assignment a) {
        return a.applicationId().getMostSignificantBits() ^ a.applicationId().getLeastSignificantBits();
    }

    /** The notice's one arrears credit for the assignment's day X (the credit of its LATE_NOTICE header). */
    private CorrectionRow onlyArrears(Assignment a, UUID noticeId) {
        List<ArrearsHeader> headers = window.headers(noticeId).stream()
                .filter(h -> a.applicationId().equals(h.assignmentId()))
                .toList();
        assertThat(headers).as("the notice's one arrears header for the assignment").hasSize(1);
        ArrearsHeader header = headers.get(0);
        assertThat(header.source()).isEqualTo("LATE_NOTICE");
        assertThat(header.date()).isEqualTo(x);
        List<CorrectionRow> found = fx.corrections(a.applicationId()).stream()
                .filter(r -> header.id().equals(r.payrollCorrectionId()))
                .toList();
        assertThat(found).as("the day's one arrears credit").hasSize(1);
        return found.get(0);
    }

    /** How many arrears headers, of any notice, the assignment has. */
    private int lateNoticeHeaders(Assignment a) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_correction WHERE source = 'LATE_NOTICE' "
                + "AND vacancy_application_id = ?", Integer.class, a.applicationId());
        return count == null ? 0 : count;
    }

    private String headerFingerprint(UUID payrollCorrectionId) {
        return jdbc.queryForObject("SELECT fingerprint FROM payroll_correction WHERE id = ?", String.class,
                payrollCorrectionId);
    }

    /** Every statutory version a credit's snapshot says it was priced under ({@code statutoryVersions}). */
    private List<UUID> snapshotVersionIds(UUID creditId) {
        return jdbc.queryForList("SELECT CAST(v.item ->> 'versionId' AS uuid) FROM payroll_credit c "
                + "CROSS JOIN LATERAL jsonb_array_elements(c.settings_snapshot -> 'statutoryVersions') AS v(item) "
                + "WHERE c.id = ?", UUID.class, creditId);
    }

    // ===================================================================================== the statutory versions

    private StatutoryCategoryView esicOn(LocalDate date) {
        return statutory.listCategories(date).stream().filter(c -> CATEGORY_CODE.equals(c.code())).findFirst()
                .orElseThrow(() -> new IllegalStateException("No ESIC category: V68 seeds it"));
    }

    /** The Employee ESIC row's identity (the same in every version of ESIC). */
    private UUID employeeEsic() {
        return window.componentId(EMPLOYEE_ESIC);
    }

    private static StatutoryRowView rowNamed(StatutoryVersionView version, String name) {
        return version.rows().stream().filter(r -> r.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalStateException("No row " + name + " in version " + version.id()));
    }

    /** A version's rate rows, by statutory component. */
    private static Map<UUID, UUID> rateIdsOf(StatutoryVersionView version) {
        Map<UUID, UUID> ids = new HashMap<>();
        version.rows().forEach(r -> ids.put(r.componentId(), r.rateId()));
        return ids;
    }

    /** The rate rows with a version's in place for its components. */
    private static Map<UUID, UUID> withRowsOf(Map<UUID, UUID> rateRows, StatutoryVersionView version) {
        Map<UUID, UUID> merged = new HashMap<>(rateRows);
        merged.putAll(rateIdsOf(version));
        return merged;
    }

    // ===================================================================================== PayRulesReader helpers

    private PreparedLaw lawInForce(LockedTerms terms, Assignment a) {
        return readOnly.execute(status -> payRules.law(terms.spec(), a.designationId(), x));
    }

    private Optional<PreparedLaw> lawOf(LockedTerms terms, Assignment a, Set<UUID> versionIds) {
        return readOnly.execute(status -> payRules.lawOfVersions(terms.spec(), a.designationId(), x, versionIds));
    }

    private static Set<UUID> versionIds(PreparedLaw law) {
        return law.versionsUsed().stream().map(VacancyPayQuote.StatutoryVersionUsed::versionId)
                .collect(Collectors.toSet());
    }

    private static UUID esicVersionOf(PreparedLaw law) {
        return law.versionsUsed().stream().filter(v -> CATEGORY_CODE.equals(v.code()))
                .map(VacancyPayQuote.StatutoryVersionUsed::versionId).findFirst()
                .orElseThrow(() -> new AssertionError("ESIC doesn't apply"));
    }

    private static Set<UUID> swapped(Set<UUID> ids, UUID out, UUID in) {
        Set<UUID> result = new HashSet<>(ids);
        assertThat(result.remove(out)).as("%s is one of the versions", out).isTrue();
        result.add(in);
        return result;
    }

    private static Set<UUID> with(Set<UUID> ids, UUID extra) {
        Set<UUID> result = new HashSet<>(ids);
        result.add(extra);
        return result;
    }

    private static Set<UUID> without(Set<UUID> ids, UUID gone) {
        Set<UUID> result = new HashSet<>(ids);
        assertThat(result.remove(gone)).as("%s is one of the versions", gone).isTrue();
        return result;
    }

    // ======================================================================================= the expectations

    /** One statutory row's side and amounts, at the stored 6 decimals (so two rows compare by value). */
    private record StatutoryAmounts(String paidBy, BigDecimal base, BigDecimal amount) {

        StatutoryAmounts {
            base = scaled(base);
            amount = scaled(amount);
        }

        StatutoryAmounts plus(StatutoryAmounts other) {
            return new StatutoryAmounts(paidBy, base.add(other.base), amount.add(other.amount));
        }

        boolean isZero() {
            return base.signum() == 0 && amount.signum() == 0;
        }
    }

    /** The target's statutory rows by component. */
    private static Map<UUID, StatutoryAmounts> statutoryOf(PayResult target) {
        Map<UUID, StatutoryAmounts> rows = new HashMap<>();
        target.statutoryRows().forEach(r -> rows.merge(r.componentId(),
                new StatutoryAmounts(r.paidBy().name(), r.base(), r.amount()), StatutoryAmounts::plus));
        return rows;
    }

    /** What the given credits' statutory lines hold together, by component (arrears lines too: base 0). */
    private Map<UUID, StatutoryAmounts> postedStatutory(Collection<UUID> creditIds) {
        Map<UUID, StatutoryAmounts> rows = new HashMap<>();
        for (UUID creditId : creditIds) {
            fx.statutoryLines(creditId).forEach(l -> rows.merge(l.componentId(),
                    new StatutoryAmounts(l.paidBy(), l.base(), l.amount()), StatutoryAmounts::plus));
        }
        return rows;
    }

    /** A correction's statutory lines by component; every one is a CORRECTION line. */
    private Map<UUID, StatutoryAmounts> correctionStatutoryOf(UUID correctionId) {
        List<StatutoryLine> lines = fx.statutoryLines(correctionId);
        assertThat(lines).as("a correction's statutory lines").allSatisfy(l ->
                assertThat(l.lineKind()).isEqualTo("CORRECTION"));
        return postedStatutory(List.of(correctionId));
    }

    /**
     * Target less posted, per statutory component (who pays from the target row, else the posted one); components whose
     * base and amount both stay the same are left out (no line is written for them).
     */
    private static Map<UUID, StatutoryAmounts> statutoryDifference(Map<UUID, StatutoryAmounts> target,
                                                                   Map<UUID, StatutoryAmounts> posted) {
        Set<UUID> components = new HashSet<>(target.keySet());
        components.addAll(posted.keySet());
        Map<UUID, StatutoryAmounts> difference = new HashMap<>();
        for (UUID component : components) {
            StatutoryAmounts t = target.get(component);
            StatutoryAmounts p = posted.get(component);
            String paidBy = t != null ? t.paidBy() : p.paidBy();
            StatutoryAmounts delta = new StatutoryAmounts(paidBy,
                    (t == null ? ZERO : t.base()).subtract(p == null ? ZERO : p.base()),
                    (t == null ? ZERO : t.amount()).subtract(p == null ? ZERO : p.amount()));
            if (!delta.isZero()) {
                difference.put(component, delta);
            }
        }
        return difference;
    }

    /** A credit's statutory lines' rate rows, by statutory component. */
    private Map<UUID, UUID> rateRows(UUID creditId) {
        Map<UUID, UUID> rows = new HashMap<>();
        fx.statutoryLines(creditId).forEach(l -> rows.put(l.componentId(), l.rateId()));
        return rows;
    }

    /** Checks that each statutory line of the credit names the expected rate row of its component. */
    private void assertOnRateRows(UUID creditId, Map<UUID, UUID> expected, String description) {
        rateRows(creditId).forEach((component, rateId) -> assertThat(rateId)
                .as("%s: the rate row of statutory component %s", description, component)
                .isEqualTo(expected.get(component)));
    }

    /** A credit's one statutory line. */
    private StatutoryLine onlyStatutoryLine(UUID creditId) {
        List<StatutoryLine> lines = fx.statutoryLines(creditId);
        assertThat(lines).as("one statutory line").hasSize(1);
        return lines.get(0);
    }

    /** A credit's one line of a statutory component. */
    private static StatutoryLine lineOf(List<StatutoryLine> lines, UUID componentId) {
        List<StatutoryLine> found = lines.stream().filter(l -> l.componentId().equals(componentId)).toList();
        assertThat(found).as("one line of statutory component %s", componentId).hasSize(1);
        return found.get(0);
    }

    /** What the given credits' lines of one statutory component add up to as base. */
    private BigDecimal baseOf(List<UUID> creditIds, UUID componentId) {
        return creditIds.stream().flatMap(id -> fx.statutoryLines(id).stream())
                .filter(l -> l.componentId().equals(componentId))
                .map(StatutoryLine::base)
                .reduce(ZERO, BigDecimal::add);
    }

    /** The notice's Employee ESIC arrears on {@code base}: base × (new rate − old rate) ÷ 100, at 6 decimals. */
    private BigDecimal arrearsOn(BigDecimal base, StatutoryVersionView notice) {
        BigDecimal oldRate = rowNamed(seedEsic, EMPLOYEE_ESIC).ratePercent();
        BigDecimal newRate = rowNamed(notice, EMPLOYEE_ESIC).ratePercent();
        return scaled(base.multiply(newRate.subtract(oldRate)).movePointLeft(2));
    }

    /** {@code base} × {@code ratePercent} ÷ 100, exact. */
    private static BigDecimal atRate(BigDecimal base, BigDecimal ratePercent) {
        return base.multiply(ratePercent).movePointLeft(2);
    }

    /** An amount at the stored 6 decimals. */
    private static BigDecimal scaled(BigDecimal amount) {
        return amount.setScale(6, RoundingMode.HALF_UP);
    }
}
