package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.CorrectionPostings.Credited;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CorrectionRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.StatutoryLine;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.shared.api.ApiVersions;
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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.LateNoticeWindow.EMPLOYEE_ESIC;
import static in.anytimework.atwbackend.payroll.credit.LateNoticeWindow.EMPLOYER_ESIC;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Step 2a-3's read side over HTTP (plan §18 AT-10): what an admin sees of a late government notice and of the
 * arrears payroll posted for it. Every request goes through MockMvc and the real security filter chain, as the
 * fixture's admin signed in with a token that carries only the permissions the test gives it (the admin is real and
 * active, so the session filter lets the request through, and the endpoint's own permission check decides).
 *
 * <ul>
 *   <li>{@code GET /api/v1/admin/payroll/late-notices}: every live late notice, newest saved first, with its range
 *       ({@code effectiveTo} is the day before the next live version), its rate changes against the live version
 *       before it, its progress (NOT_STARTED, PENDING, DONE, or NOT_AUTOMATIC with the reason) and what was posted
 *       (the days, and the credits and statutory totals that aren't FORFEITED). Refused without
 *       {@code payroll.view_credits}.</li>
 *   <li>{@code GET /api/v1/admin/payroll/corrections?source=}: attendance corrections, late-notice arrears or both, the
 *       total honouring the filter; a LATE_NOTICE row names its notice and no maker or checker. A source that isn't one
 *       of the two is a 400.</li>
 *   <li>{@code GET /api/v1/admin/payroll/credits/{id}}: an arrears credit shows its LATE_NOTICE header (the notice, no
 *       person) and its one ARREARS line, and the credit it corrects lists it. {@code GET .../reports/payslip}: the
 *       month's Corrections block lists the arrears with their change summary.</li>
 * </ul>
 *
 * <p><b>Isolation.</b> The statutory law is one global law every test in {@code atw_test} shares, and a saved version
 * is permanent, so every notice is saved through {@link LateNoticeWindow}: a week no credit uses yet, the notice
 * bounded to it by an unchanged version from the week after, the listener's passes awaited, and afterwards every
 * version deleted again with all that points at it, the law in force on the week checked to be the one before. A test
 * that needs two notices opens a second window after the first (the next free week); it is closed first, because the
 * law in force on its week is the first window's bounding version. Not {@code @Transactional}: the passes commit in
 * transactions of their own.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LateNoticeReadSideIntegrationTest {

    private static final String LATE_NOTICES = ApiVersions.V1 + "/admin/payroll/late-notices";
    private static final String CORRECTIONS = ApiVersions.V1 + "/admin/payroll/corrections";
    private static final String CREDIT = ApiVersions.V1 + "/admin/payroll/credits/";
    private static final String PAYSLIP = ApiVersions.V1 + "/admin/payroll/reports/payslip";
    /** The permission of the late-notices list, the corrections list and the credit detail. */
    private static final String VIEW_CREDITS = "payroll.view_credits";
    /** The permission of the pay slip (and a payroll permission that isn't {@link #VIEW_CREDITS}). */
    private static final String VIEW_REPORTS = "payroll.view_reports";

    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    private static final Integer UNPAID_TRIAL_HOURS = 4;
    /** Example 9's new Employee ESIC rate (0.75% → 1%). */
    private static final String NEW_EMPLOYEE_ESIC_RATE = "1.00";
    private static final String RATE_NOTICE_REASON = "ESIC notice received late";
    private static final String WIDE_NOTICE_REASON = "ESIC notice with a wage ceiling received late";
    /** The reason payroll gives a notice that changes Employer ESIC's wage ceiling besides a rate. */
    private static final String NOT_ONLY_RATES = "Not only a rate change: the wage ceiling of Employer ESIC changed";
    /** What the pass of a version that changes nothing (a bounding version) says. */
    private static final String ONLY_NAMES = "Only names or report fields changed: no credit already made changes.";
    /** An attendance correction's check-out: the day credited as 09:00 to 18:00 was only a morning. */
    private static final LocalTime EARLY_CHECK_OUT = LocalTime.of(13, 0);
    /** The characters the arrears texts use: the arrow, the multiplication sign and the minus sign. */
    private static final String ARROW = "\u2192";
    private static final String TIMES = "\u00d7";
    private static final String MINUS = "\u2212";
    /** Reads the responses, every JSON number with a fraction as a BigDecimal, so 6-decimal amounts compare exactly. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @Autowired
    private ApplicationContext context;
    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    private CorrectionPostings postings;
    private MockMvc mvc;
    /** The test's first week of law (every test that saves a notice opens it). */
    private LateNoticeWindow first;
    /** A second week, opened after the first by a test that needs two notices of the same category. */
    private LateNoticeWindow second;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        postings = new CorrectionPostings(fx, context);
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @BeforeEach
    void newWindows() {
        first = new LateNoticeWindow(context);
        second = new LateNoticeWindow(context);
    }

    /**
     * The listener's passes first (they may still be posting), then the test's credits and headers, then the versions
     * it saved with whatever still points at them: the second window before the first (see the class Javadoc), each
     * closed even when an earlier step failed.
     */
    @AfterEach
    void deleteTheTestsOwnRows() {
        SecurityContextHolder.clearContext();
        TestSecurityContextHolder.clearContext();
        try {
            second.awaitPasses();
            first.awaitPasses();
            fx.cleanUp();
        } finally {
            try {
                second.close();
            } finally {
                first.close();
            }
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ===================================================================================== the late-notices list

    /**
     * The list shows every live late notice, newest saved first, each in its own state:
     *
     * <ul>
     *   <li>a rate-only notice whose pass posted arrears on three days is DONE, from its date to the day before the
     *       bounding version, with its rate change, the three days posted, but only the two credits and their worker
     *       statutory that are still paid: the third day was an unpaid trial's, which failed after the pass, so its
     *       arrears were forfeited with it;</li>
     *   <li>a notice that also changes a wage ceiling is NOT_AUTOMATIC with the reason and nothing posted, and still
     *       shows its rate change;</li>
     *   <li>a notice payroll hasn't looked at yet (no progress row) is NOT_STARTED, and one a pass left unfinished is
     *       PENDING (both set with plain SQL: in the tests the listener's pass finishes a notice at once).</li>
     * </ul>
     *
     * A version saved without the late-notice option (the seed) isn't listed. The bounding versions' rate changes are
     * not checked: the list works them out against the live version before them now, which is the notice saved after
     * them, not the law their pass compared them with.
     */
    @Test
    void theLateNoticesList_showsEachNoticesProgress_range_rateChanges_andWhatWasPosted_newestFirst() throws Exception {
        LocalDate x = first.open();
        Assignment a = daily(fx.company(), x, null);
        Assignment trial = daily(fx.company(), x, UNPAID_TRIAL_HOURS);
        postings.credit(a, x, SHIFT_END);
        postings.credit(a, x.plusDays(1), SHIFT_END);
        postings.credit(trial, x, SHIFT_END, null, false, CorrectionPostings.UNPAID_TRIAL_UNDECIDED);
        UUID firstBound = first.bound().version().id();
        UUID rateNotice = first.saveNotice(raisedEmployeeEsic(first), RATE_NOTICE_REASON).version().id();
        assertThat(first.awaitPass(rateNotice)).isEqualTo("COMPLETED");
        ingestion.forfeitHeldCredits(trial.applicationId());
        List<CorrectionRow> paid = fx.corrections(a.applicationId());
        assertThat(paid).as("the two Daily days' arrears").hasSize(2)
                .allSatisfy(c -> assertThat(c.credit().status()).isEqualTo("RELEASED"));
        assertThat(fx.corrections(trial.applicationId())).as("the trial day's arrears, forfeited with the trial")
                .singleElement().satisfies(c -> {
                    assertThat(c.credit().status()).isEqualTo("FORFEITED");
                    assertThat(c.credit().workerStatutory()).isPositive();
                });

        LocalDate y = second.open();
        UUID secondBound = second.bound().version().id();
        List<StatutorySnapshot.Row> wideRows = LateNoticeWindow.change(raisedEmployeeEsic(second), EMPLOYER_ESIC,
                r -> LateNoticeWindow.ceiling(r, "21000.00"));
        UUID wideNotice = second.saveNotice(wideRows, WIDE_NOTICE_REASON).version().id();
        assertThat(second.awaitPass(wideNotice)).isEqualTo("COMPLETED");

        assertThat(jdbc.update("DELETE FROM payroll_late_notice_arrears WHERE statutory_category_version_id = ?",
                firstBound)).as("the first bounding version's progress row").isOne();
        second.reopen(secondBound);
        UUID categoryId = esicCategoryId();

        JsonNode data = data(get(LATE_NOTICES), admin(VIEW_CREDITS));

        assertThat(ids(data, "statutoryCategoryVersionId")).as("a version saved without the option isn't listed")
                .doesNotContain(seedVersion(categoryId));
        List<JsonNode> mine = rowsOf(data, List.of(rateNotice, firstBound, wideNotice, secondBound));
        assertThat(mine.stream().map(row -> uuid(row, "statutoryCategoryVersionId")).toList())
                .as("newest saved first").containsExactly(wideNotice, secondBound, rateNotice, firstBound);
        List<Instant> savedAt = mine.stream().map(row -> Instant.parse(text(row, "savedAt"))).toList();
        for (int i = 1; i < savedAt.size(); i++) {
            assertThat(savedAt.get(i)).as("saved before the row above it").isBefore(savedAt.get(i - 1));
        }
        for (JsonNode row : mine) {
            assertThat(uuid(row, "categoryId")).isEqualTo(categoryId);
            assertThat(text(row, "categoryCode")).isEqualTo(LateNoticeWindow.CATEGORY_CODE);
            assertThat(text(row, "categoryName")).isEqualTo(first.categoryName());
            assertThat(text(row.path("savedBy"), "userType")).as("saved by the test, signed in as nobody")
                    .isEqualTo("SYSTEM");
            assertThat(text(row.path("savedBy"), "name")).isEqualTo("System");
        }

        JsonNode notAutomatic = mine.get(0);
        assertThat(text(notAutomatic, "status")).isEqualTo("NOT_AUTOMATIC");
        assertThat(text(notAutomatic, "notAutomaticReason")).isEqualTo(NOT_ONLY_RATES);
        assertThat(text(notAutomatic, "effectiveFrom")).isEqualTo(y.toString());
        assertThat(text(notAutomatic, "effectiveTo")).as("the day before its bounding version")
                .isEqualTo(y.plusDays(6).toString());
        assertThat(text(notAutomatic, "reason")).isEqualTo(WIDE_NOTICE_REASON);
        assertRaisedEmployeeEsic(notAutomatic, second);
        assertNothingPosted(notAutomatic);
        assertThat(text(notAutomatic, "lastSummary")).isEqualTo(NOT_ONLY_RATES);
        assertPresent(notAutomatic, "lastRunAt", "completedAt");

        JsonNode pending = mine.get(1);
        assertThat(text(pending, "status")).isEqualTo("PENDING");
        assertThat(text(pending, "effectiveFrom")).isEqualTo(second.end().toString());
        assertEffectiveTo(pending, dayBeforeNextLiveVersion(categoryId, second.end()));
        assertAbsent(pending, "notAutomaticReason", "completedAt");
        assertPresent(pending, "lastRunAt");
        assertThat(text(pending, "lastSummary")).as("what its last pass did").isEqualTo(ONLY_NAMES);
        assertNothingPosted(pending);

        JsonNode done = mine.get(2);
        assertThat(text(done, "status")).isEqualTo("DONE");
        assertThat(text(done, "effectiveFrom")).isEqualTo(x.toString());
        assertThat(text(done, "effectiveTo")).as("the day before its bounding version")
                .isEqualTo(x.plusDays(6).toString());
        assertThat(text(done, "reason")).isEqualTo(RATE_NOTICE_REASON);
        assertAbsent(done, "notAutomaticReason");
        assertRaisedEmployeeEsic(done, first);
        assertThat(count(done, "daysPosted")).as("every day posted, the forfeited trial day's too").isEqualTo(3);
        assertThat(count(done, "creditsPosted")).as("not the FORFEITED arrears").isEqualTo(2);
        assertThat(decimal(done, "workerStatutoryTotal")).as("the two arrears still paid")
                .isEqualByComparingTo(paid.get(0).credit().workerStatutory().add(paid.get(1).credit().workerStatutory()))
                .isPositive();
        assertThat(decimal(done, "companyStatutoryTotal")).as("Employer ESIC's rate didn't change")
                .isEqualByComparingTo(ZERO);
        assertThat(text(done, "lastSummary"))
                .isEqualTo("3 day(s) posted (3 credit(s)), 0 line(s) not automatic, 0 failed.");
        assertPresent(done, "lastRunAt", "completedAt");

        JsonNode notStarted = mine.get(3);
        assertThat(text(notStarted, "status")).isEqualTo("NOT_STARTED");
        assertThat(text(notStarted, "effectiveFrom")).isEqualTo(first.end().toString());
        assertEffectiveTo(notStarted, dayBeforeNextLiveVersion(categoryId, first.end()));
        assertAbsent(notStarted, "notAutomaticReason", "lastRunAt", "completedAt", "lastSummary");
        assertNothingPosted(notStarted);
    }

    /**
     * The list has no permission of its own, it is the credits': another payroll permission gets 403 with the error
     * envelope, no token 401, and {@code payroll.view_credits} the list.
     */
    @Test
    void theLateNoticesList_needsTheCreditsPermission() throws Exception {
        mvc.perform(get(LATE_NOTICES).with(admin(VIEW_REPORTS)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        mvc.perform(get(LATE_NOTICES))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
        mvc.perform(get(LATE_NOTICES).with(admin(VIEW_CREDITS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isArray());
    }

    // ===================================================================================== the corrections list

    /**
     * One company with an attendance correction (on a day the week before the notice's week, so not one of its days)
     * and a notice's arrears on two days: left out, {@code source} lists all three rows, newest posted first (the
     * arrears were posted after the attendance correction); LATE_NOTICE lists the two arrears and ATTENDANCE the one
     * correction, {@code totalElements} counting only what the filter keeps, also when it comes from the count query
     * (pages of one row: Spring Data only runs the count query when the first page is full). A LATE_NOTICE row names
     * its notice and carries the texts payroll wrote, with no maker, checker or self-approval (the system posted it);
     * an ATTENDANCE row names no notice and keeps its maker and checker.
     */
    @Test
    void theCorrectionsList_filtersBySource_andALateNoticeRowNamesItsNotice_butNoMakerOrChecker() throws Exception {
        LocalDate x = first.open();
        Company company = fx.newCompany();
        Assignment a = daily(company, x, null);
        postings.credit(a, x, SHIFT_END);
        postings.credit(a, x.plusDays(1), SHIFT_END);
        LocalDate weekBefore = x.minusDays(7);
        Assignment b = daily(company, weekBefore, null);
        Credited day = postings.credit(b, weekBefore, SHIFT_END);
        CorrectionResult attendance = postings.post(CorrectionPostings.correctedTo(b, day, EARLY_CHECK_OUT));
        first.bound();
        UUID notice = first.saveNotice(raisedEmployeeEsic(first), RATE_NOTICE_REASON).version().id();
        assertThat(first.awaitPass(notice)).isEqualTo("COMPLETED");
        List<CorrectionRow> arrears = fx.corrections(a.applicationId());
        assertThat(arrears).as("one arrears correction per credit").hasSize(2);
        List<CorrectionRow> fixes = fx.corrections(b.applicationId());
        assertThat(fixes).as("the attendance correction's credits").isNotEmpty()
                .allSatisfy(c -> assertThat(c.payrollCorrectionId()).isEqualTo(attendance.payrollCorrectionId()));
        UUID firstArrears = arrears.get(0).payrollCorrectionId();
        UUID secondArrears = arrears.get(1).payrollCorrectionId();

        JsonNode both = data(corrections(company), admin(VIEW_CREDITS));
        assertThat(count(both, "totalElements")).isEqualTo(3);
        assertThat(ids(both.path("content"), "payrollCorrectionId"))
                .containsExactlyInAnyOrder(firstArrears, secondArrears, attendance.payrollCorrectionId())
                .as("newest posted first").endsWith(attendance.payrollCorrectionId());

        JsonNode lateNotice = data(corrections(company).param("source", "LATE_NOTICE"), admin(VIEW_CREDITS));
        assertThat(count(lateNotice, "totalElements")).as("the total honours the filter").isEqualTo(2);
        JsonNode lateNoticeRows = lateNotice.path("content");
        assertThat(ids(lateNoticeRows, "payrollCorrectionId")).containsExactlyInAnyOrder(firstArrears, secondArrears);
        for (CorrectionRow posted : arrears) {
            CreditRow c = posted.credit();
            JsonNode row = rowOf(lateNoticeRows, "payrollCorrectionId", posted.payrollCorrectionId());
            assertThat(text(row, "source")).isEqualTo("LATE_NOTICE");
            assertThat(uuid(row, "statutoryCategoryVersionId")).as("the notice").isEqualTo(notice);
            assertAbsent(row, "requestedByAdminId", "requestedBy", "approvedByAdminId", "approvedBy");
            assertThat(flag(row, "selfApproved")).isFalse();
            assertThat(text(row, "reason")).isEqualTo(headerReason(first, x, RATE_NOTICE_REASON));
            assertThat(text(row, "changeSummary")).isEqualTo(changeSummary(x));
            assertThat(uuid(row, "companyId")).isEqualTo(company.id());
            assertThat(uuid(row, "vacancyApplicationId")).isEqualTo(a.applicationId());
            assertThat(uuid(row, "workerId")).isEqualTo(a.workerId());
            assertThat(text(row, "workDate")).isEqualTo(c.date().toString());
            assertThat(text(row, "payrollMonth")).isEqualTo(YearMonth.from(c.payrollMonth()).toString());
            assertPresent(row, "postedAt");
            assertThat(text(row, "status")).isEqualTo("RELEASED");
            assertThat(count(row, "creditCount")).isOne();
            assertThat(decimal(row, "grossChange")).isEqualByComparingTo(ZERO);
            assertThat(decimal(row, "netChange")).isEqualByComparingTo(c.net()).isNegative();
            assertThat(decimal(row, "toRecover")).as("released pay that is owed back")
                    .isEqualByComparingTo(c.net().negate());
        }

        JsonNode attendanceOnly = data(corrections(company).param("source", "ATTENDANCE"), admin(VIEW_CREDITS));
        assertThat(count(attendanceOnly, "totalElements")).as("the total honours the filter").isOne();
        JsonNode row = rowOf(attendanceOnly.path("content"), "payrollCorrectionId", attendance.payrollCorrectionId());
        assertThat(text(row, "source")).isEqualTo("ATTENDANCE");
        assertAbsent(row, "statutoryCategoryVersionId");
        assertThat(uuid(row, "requestedByAdminId")).as("the maker").isEqualTo(fx.adminId());
        assertThat(uuid(row, "approvedByAdminId")).as("the checker").isEqualTo(fx.approverId());
        assertPresent(row, "requestedBy", "approvedBy");
        assertThat(flag(row, "selfApproved")).isFalse();
        assertThat(text(row, "reason")).isEqualTo(CorrectionPostings.REASON);
        assertThat(text(row, "workDate")).isEqualTo(weekBefore.toString());
        assertThat(count(row, "creditCount")).isEqualTo(fixes.size());

        assertThat(totalWithPagesOfOne(company, null)).as("the count query's total").isEqualTo(3);
        assertThat(totalWithPagesOfOne(company, "LATE_NOTICE")).as("the count query honours the filter").isEqualTo(2);
        assertThat(totalWithPagesOfOne(company, "ATTENDANCE")).as("the count query honours the filter").isOne();
    }

    /** A {@code source} that is neither ATTENDANCE nor LATE_NOTICE is the client's mistake: 400, not a 500. */
    @Test
    void theCorrectionsList_refusesASourceThatIsntOneOfTheTwo() throws Exception {
        mvc.perform(get(CORRECTIONS).param("source", "MANUAL").with(admin(VIEW_CREDITS)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("Invalid value for parameter 'source'"));
    }

    // ======================================================================== the credit detail and the pay slip

    /**
     * An arrears credit's detail shows its LATE_NOTICE header (the notice and payroll's texts; no attendance decision,
     * maker or checker), the credit it corrects, and its one ARREARS line: on the notice's Employee ESIC rate row (its
     * name, category and new rate), base 0, worth the worker statutory change, its working as the note; no earning
     * line. The corrected credit's detail lists the arrears credit. The pay slip of the month lists it in its
     * Corrections block with the change summary and the reason, the type of the credit it corrects, its amounts, and
     * "to recover" (released pay that went below zero).
     */
    @Test
    void anArrearsCreditsDetail_namesItsNoticeAndHasOneArrearsLine_andThePayslipListsItAsACorrection()
            throws Exception {
        LocalDate x = first.open();
        Assignment a = daily(fx.company(), x, null);
        CreditRow original = postings.credit(a, x, SHIFT_END).only();
        first.bound();
        UUID notice = first.saveNotice(raisedEmployeeEsic(first), RATE_NOTICE_REASON).version().id();
        assertThat(first.awaitPass(notice)).isEqualTo("COMPLETED");
        List<CorrectionRow> found = fx.corrections(a.applicationId());
        assertThat(found).as("one arrears correction").hasSize(1);
        CorrectionRow posted = found.get(0);
        CreditRow c = posted.credit();
        UUID employeeEsic = first.componentId(EMPLOYEE_ESIC);
        BigDecimal base = lineOf(fx.statutoryLines(original.id()), employeeEsic).base();

        JsonNode detail = data(get(CREDIT + c.id()), admin(VIEW_CREDITS));
        assertThat(text(detail, "creditType")).isEqualTo("CORRECTION");
        assertThat(uuid(detail, "correctsCreditId")).isEqualTo(original.id());
        assertThat(uuid(detail, "payrollCorrectionId")).isEqualTo(posted.payrollCorrectionId());
        assertThat(text(detail, "status")).isEqualTo("RELEASED");
        assertThat(flag(detail, "toRecover")).as("released, and below zero").isTrue();
        JsonNode header = detail.path("correction");
        assertThat(uuid(header, "id")).isEqualTo(posted.payrollCorrectionId());
        assertThat(text(header, "source")).isEqualTo("LATE_NOTICE");
        assertThat(uuid(header, "statutoryCategoryVersionId")).as("the notice").isEqualTo(notice);
        assertThat(text(header, "reason")).isEqualTo(headerReason(first, x, RATE_NOTICE_REASON));
        assertThat(text(header, "changeSummary")).isEqualTo(changeSummary(x));
        assertAbsent(header, "attendanceApprovalId", "requestedByAdminId", "requestedBy", "approvedByAdminId",
                "approvedBy");
        assertThat(flag(header, "selfApproved")).isFalse();
        assertPresent(header, "postedAt");
        assertThat(uuid(detail.path("original"), "id")).isEqualTo(original.id());
        assertThat(text(detail.path("original"), "creditType")).isEqualTo(original.type());
        JsonNode lines = detail.path("statutory");
        assertThat(lines.size()).as("one ARREARS line: only Employee ESIC's rate changed").isOne();
        JsonNode line = lines.get(0);
        assertThat(text(line, "lineKind")).isEqualTo("ARREARS");
        assertThat(uuid(line, "statutoryComponentId")).isEqualTo(employeeEsic);
        assertThat(uuid(line, "statutoryComponentRateId")).as("the notice's rate row")
                .isEqualTo(first.rateId(notice, EMPLOYEE_ESIC));
        assertThat(text(line, "categoryCode")).isEqualTo(LateNoticeWindow.CATEGORY_CODE);
        assertThat(text(line, "name")).isEqualTo(EMPLOYEE_ESIC);
        assertThat(text(line, "paidBy")).isEqualTo("WORKER");
        assertThat(decimal(line, "ratePercent")).as("the notice's rate").isEqualByComparingTo(NEW_EMPLOYEE_ESIC_RATE);
        assertThat(decimal(line, "baseAmount")).as("arrears pay no new wages").isEqualByComparingTo(ZERO);
        assertThat(decimal(line, "amount")).isEqualByComparingTo(c.workerStatutory()).isPositive();
        assertThat(text(line, "note")).isEqualTo("Arrears: " + PayText.inr(base) + " " + TIMES + " (1.00% " + MINUS
                + " 0.75%), late government notice of " + PayText.date(first.savedOn(notice)));
        assertThat(detail.path("earnings").size()).as("arrears change no pay").isZero();

        JsonNode corrected = data(get(CREDIT + original.id()), admin(VIEW_CREDITS));
        assertAbsent(corrected, "correction", "original");
        JsonNode chain = corrected.path("corrections");
        assertThat(chain.size()).as("the corrections of the credit").isOne();
        assertThat(uuid(chain.get(0), "id")).isEqualTo(c.id());
        assertThat(uuid(chain.get(0), "payrollCorrectionId")).isEqualTo(posted.payrollCorrectionId());
        assertThat(text(chain.get(0), "status")).isEqualTo("RELEASED");

        YearMonth month = YearMonth.from(c.payrollMonth());
        JsonNode slip = data(get(PAYSLIP).param("workerId", a.workerId().toString())
                .param("month", month.toString()), admin(VIEW_REPORTS));
        JsonNode block = slip.path("corrections");
        assertThat(block.size()).as("the month's one correction: the arrears").isOne();
        JsonNode entry = block.get(0);
        assertThat(uuid(entry, "creditId")).isEqualTo(c.id());
        assertThat(uuid(entry, "payrollCorrectionId")).isEqualTo(posted.payrollCorrectionId());
        assertThat(text(entry, "workDate")).isEqualTo(x.toString());
        assertThat(text(entry, "correctedCreditType")).isEqualTo(original.type());
        assertThat(text(entry, "changeSummary")).isEqualTo(changeSummary(x));
        assertThat(text(entry, "reason")).isEqualTo(headerReason(first, x, RATE_NOTICE_REASON));
        assertThat(decimal(entry, "grossChange")).isEqualByComparingTo(ZERO);
        assertThat(decimal(entry, "workerStatutoryChange")).isEqualByComparingTo(c.workerStatutory());
        assertThat(decimal(entry, "netChange")).isEqualByComparingTo(c.net());
        assertThat(text(entry, "status")).isEqualTo("RELEASED");
        assertThat(flag(entry, "toRecover")).isTrue();
        assertThat(ids(slip.path("lineItems"), "id")).as("the day and its arrears")
                .containsExactlyInAnyOrder(original.id(), c.id());
    }

    // ================================================================================================ helpers

    /** A Daily ₹1,000-a-day assignment for a new worker, Monday to Saturday of a week; an unpaid trial if given. */
    private Assignment daily(Company company, LocalDate monday, Integer unpaidTrialHours) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, monday, monday.plusDays(5), false,
                null, unpaidTrialHours, false);
    }

    /** The rows of the window's law with Employee ESIC raised to 1% (Example 9): a change of one rate only. */
    private static List<StatutorySnapshot.Row> raisedEmployeeEsic(LateNoticeWindow window) {
        return LateNoticeWindow.change(window.rows(), EMPLOYEE_ESIC,
                r -> LateNoticeWindow.rate(r, NEW_EMPLOYEE_ESIC_RATE));
    }

    /** An arrears header's reason: the notice's category and date, then the reason the Super Admin wrote. */
    private static String headerReason(LateNoticeWindow window, LocalDate from, String noticeReason) {
        return "Late government notice (" + window.categoryName() + " from " + PayText.date(from) + "): "
                + noticeReason;
    }

    /** An arrears header's change summary for Example 9's notice from {@code from}. */
    private static String changeSummary(LocalDate from) {
        return "Arrears: Employee ESIC 0.75% " + ARROW + " 1.00% from " + PayText.date(from);
    }

    /** The row's one rate change: Employee ESIC (the worker's share) from 0.75% to 1.00%. */
    private static void assertRaisedEmployeeEsic(JsonNode row, LateNoticeWindow window) {
        JsonNode changes = row.path("rateChanges");
        assertThat(changes.size()).as("the rate changes of %s", row).isOne();
        JsonNode change = changes.get(0);
        assertThat(uuid(change, "componentId")).isEqualTo(window.componentId(EMPLOYEE_ESIC));
        assertThat(text(change, "name")).isEqualTo(EMPLOYEE_ESIC);
        assertThat(text(change, "paidBy")).isEqualTo("WORKER");
        assertThat(decimal(change, "oldRatePercent")).isEqualByComparingTo(LateNoticeWindow.OLD_EMPLOYEE_ESIC_RATE);
        assertThat(decimal(change, "newRatePercent")).isEqualByComparingTo(NEW_EMPLOYEE_ESIC_RATE);
    }

    /** No day, no credit and no money posted for the notice (the totals are 0, never left out). */
    private static void assertNothingPosted(JsonNode row) {
        assertThat(count(row, "daysPosted")).isZero();
        assertThat(count(row, "creditsPosted")).isZero();
        assertThat(decimal(row, "workerStatutoryTotal")).isEqualByComparingTo(ZERO);
        assertThat(decimal(row, "companyStatutoryTotal")).isEqualByComparingTo(ZERO);
    }

    /** {@code effectiveTo} is the day before the next live version, left out when none follows. */
    private static void assertEffectiveTo(JsonNode row, Optional<LocalDate> expected) {
        if (expected.isPresent()) {
            assertThat(text(row, "effectiveTo")).isEqualTo(expected.get().toString());
        } else {
            assertAbsent(row, "effectiveTo");
        }
    }

    /** The day before the category's next live version after {@code date}; empty when none follows. */
    private Optional<LocalDate> dayBeforeNextLiveVersion(UUID categoryId, LocalDate date) {
        LocalDate next = jdbc.queryForObject("SELECT min(effective_from) FROM statutory_category_version "
                + "WHERE statutory_category_id = ? AND status = 'ACTIVE' AND effective_from > ?", LocalDate.class,
                categoryId, date);
        return Optional.ofNullable(next).map(d -> d.minusDays(1));
    }

    private UUID esicCategoryId() {
        return jdbc.queryForObject("SELECT id FROM statutory_category WHERE code = ?", UUID.class,
                LateNoticeWindow.CATEGORY_CODE);
    }

    /** The category's V68 seed version: its first live version, saved without the late-notice option. */
    private UUID seedVersion(UUID categoryId) {
        return jdbc.queryForObject("SELECT id FROM statutory_category_version WHERE statutory_category_id = ? "
                + "AND status = 'ACTIVE' AND NOT late_notice ORDER BY effective_from, created_at LIMIT 1", UUID.class,
                categoryId);
    }

    private static StatutoryLine lineOf(List<StatutoryLine> lines, UUID componentId) {
        List<StatutoryLine> found = lines.stream().filter(l -> l.componentId().equals(componentId)).toList();
        assertThat(found).as("one line of statutory component %s", componentId).hasSize(1);
        return found.get(0);
    }

    // ================================================================================================ the HTTP side

    /** The company's corrections list request (every month, every source unless the test adds {@code source}). */
    private static MockHttpServletRequestBuilder corrections(Company company) {
        return get(CORRECTIONS).param("companyId", company.id().toString());
    }

    /**
     * The company's corrections list's {@code totalElements} (of one {@code source}, or all when null) read from pages
     * of one row: the first page is full, so Spring Data takes the total from the count query, not from the page.
     */
    private long totalWithPagesOfOne(Company company, String source) throws Exception {
        MockHttpServletRequestBuilder request = corrections(company).param("size", "1");
        if (source != null) {
            request.param("source", source);
        }
        JsonNode page = data(request, admin(VIEW_CREDITS));
        assertThat(page.path("content").size()).as("a page of one row").isOne();
        return count(page, "totalElements");
    }

    /**
     * The fixture's admin (real and active, so the session filter lets the request through) signed in with a token
     * that carries only {@code permissions}, as the login would issue it: its subject, its security version and its
     * authorities claim, read by the application's own converter.
     */
    private RequestPostProcessor admin(String... permissions) {
        Integer securityVersion = jdbc.queryForObject("SELECT security_version FROM admin_user WHERE id = ?",
                Integer.class, fx.adminId());
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(fx.adminId().toString())
                .claim("sv", securityVersion)
                .claim("super_admin", false)
                .claim("authorities", List.of(permissions))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        return SecurityMockMvcRequestPostProcessors.authentication(jwtAuthenticationConverter.convert(jwt));
    }

    /** Sends {@code request} as {@code who}, expects 200 with the success envelope, and returns its {@code data}. */
    private JsonNode data(MockHttpServletRequestBuilder request, RequestPostProcessor who) throws Exception {
        MvcResult result = mvc.perform(request.with(who))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    /** The rows of {@code array} whose {@code statutoryCategoryVersionId} is one of {@code ids}, in the list's order. */
    private static List<JsonNode> rowsOf(JsonNode array, List<UUID> ids) {
        List<JsonNode> rows = new ArrayList<>();
        for (JsonNode row : array) {
            if (ids.contains(uuid(row, "statutoryCategoryVersionId"))) {
                rows.add(row);
            }
        }
        assertThat(rows).as("one row for each of %s", ids).hasSize(ids.size());
        return rows;
    }

    /** The one row of {@code array} whose {@code field} is {@code id}. */
    private static JsonNode rowOf(JsonNode array, String field, UUID id) {
        List<JsonNode> found = new ArrayList<>();
        for (JsonNode row : array) {
            if (id.toString().equals(row.path(field).asString())) {
                found.add(row);
            }
        }
        assertThat(found).as("the row with %s %s", field, id).hasSize(1);
        return found.get(0);
    }

    /** The {@code field} of every row of {@code array}, in its order. */
    private static List<UUID> ids(JsonNode array, String field) {
        assertThat(array.isArray()).as("a JSON array: %s", array).isTrue();
        List<UUID> ids = new ArrayList<>();
        for (JsonNode row : array) {
            ids.add(uuid(row, field));
        }
        return ids;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isString()).as("%s is a string in %s", field, node).isTrue();
        return value.stringValue();
    }

    private static UUID uuid(JsonNode node, String field) {
        return UUID.fromString(text(node, field));
    }

    private static BigDecimal decimal(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isNumber()).as("%s is a number in %s", field, node).isTrue();
        return value.decimalValue();
    }

    private static long count(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isIntegralNumber()).as("%s is a whole number in %s", field, node).isTrue();
        return value.longValue();
    }

    private static boolean flag(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isBoolean()).as("%s is true or false in %s", field, node).isTrue();
        return value.booleanValue();
    }

    /** The fields are left out (empty fields aren't written) or null. */
    private static void assertAbsent(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.path(field);
            assertThat(value.isMissingNode() || value.isNull()).as("%s is left out of %s", field, node).isTrue();
        }
    }

    private static void assertPresent(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.path(field);
            assertThat(value.isMissingNode() || value.isNull()).as("%s is in %s", field, node).isFalse();
        }
    }
}
