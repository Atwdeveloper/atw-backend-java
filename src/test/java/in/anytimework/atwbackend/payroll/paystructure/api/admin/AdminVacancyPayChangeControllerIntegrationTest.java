package in.anytimework.atwbackend.payroll.paystructure.api.admin;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureDraftService;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureVersionView;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The Super Admin pay terms change endpoints over real HTTP (payroll redesign step 2e, spec section 8 T2): who may
 * call them, the 400s an incomplete request gets, and one move of a vacancy from preview to save, read and cancel,
 * with the JSON field names the frontend reads.
 *
 * <ul>
 *   <li>All six endpoints are for a Super Admin only: an admin with {@code vacancy.view} gets 403 on each (the same
 *       token still reads the vacancy's pay terms, so the 403 is the Super Admin rule, not a broken session), and a
 *       request without a token gets 401.</li>
 *   <li>A missing scope or date, no values, "starts after" hours of 25 and a reason of 501 characters are refused by
 *       the request's own validation with 400 {@code VALIDATION_ERROR}, naming the one field to fix; a type move that
 *       names a vacancy is the service's own 400. Nothing is saved.</li>
 *   <li>A move of one vacancy: the preview (target, impact, money, the vacancy's row, notes), the save (the result and
 *       its notes, a SCHEDULED period on the vacancy's pay terms, the worker to tell), the change as the change
 *       endpoint shows it (who saved it, its details) and its cancel (who cancelled it and why; the period is gone).
 *       A second cancel is refused with 422, and an unknown change is 404.</li>
 *   <li>A lock break preview of Overtime Pay shows the value it changes and saves nothing.</li>
 * </ul>
 *
 * <p><b>How.</b> {@link CreditTestFixture} creates the master data, a company and one Daily vacancy with one worker,
 * running from today far into the future. A move needs a newer version of the vacancy's Pay Structure, so the class
 * activates a copy of the Daily Pay Structure's latest version, from a date 45 days ahead (or the day after the latest
 * version's start, when that is later): the vacancy, published before it, stays on the version in force today. The
 * class removes that version at the end and puts the structure row back as it was, as
 * {@code PayStructureConcurrencyIntegrationTest} does. The requests go through MockMvc with Spring Security, signed in
 * with a JWT for a real admin row (the session filter checks it), as
 * {@code AdminPayrollChangeNoticeControllerIntegrationTest} does. Each test deletes the changes it saved; the class
 * deletes the version, the fixture's data and its admins.</p>
 *
 * <p>The change-notice switch is off in the test profile, so no email goes out here:
 * {@code VacancyPayChangeNoticeIntegrationTest} covers the notices.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminVacancyPayChangeControllerIntegrationTest {

    private static final String BASE = ApiVersions.V1 + "/admin/payroll/vacancies";
    private static final String MOVE_PREVIEW = BASE + "/pay-terms/move/preview";
    private static final String MOVE = BASE + "/pay-terms/move";
    private static final String CHANGES = BASE + "/pay-terms/changes/";
    private static final String SUPER_ADMIN = "SUPER_ADMIN";
    private static final String VACANCY_VIEW = "vacancy.view";
    private static final String SUPER_ADMIN_NAME = "Pay Change API Super Admin";
    /** Above the fixture's minimum wage of 300 a day, as in {@code ChangeNoticeServiceIntegrationTest}. */
    private static final BigDecimal PAY_RATE = new BigDecimal("500.00");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** The Pay Structure's child tables, children first: the order the test version's rows are deleted in. */
    private static final List<String> CHILD_TABLES = List.of(
            "pay_component_base_item",
            "pay_structure_component_statutory",
            "pay_structure_statutory_category",
            "pay_structure_component",
            "pay_structure_version",
            "pay_component");
    /** The preview's first two notes ({@code VacancyPayChangeService}). */
    private static final String PREVIEW_RECHECK = "Saving runs every check again and saves only the vacancies that"
            + " still pass.";
    private static final String PREVIEW_WORKERS = "Workers aren't messaged yet (no worker app or SMS template): saving"
            + " records the workers to tell.";
    /** The scope line of a pay terms change's impact ({@code ChangeImpactService}). */
    private static final String PAY_CHANGE_SCOPE = "The running vacancies whose pay terms this change moves or whose"
            + " lock it breaks";

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;
    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private PayStructureDraftService draftService;

    private MockMvc mvc;
    private LocalDate today;
    private UUID superAdminId;
    private UUID viewerId;
    private CreditTestFixture fx;
    private Assignment vacancy;
    private String vacancyCode;
    private String companyName;
    /** The version the vacancy was published on (in force today). */
    private UUID fromVersionId;
    private int fromVersionNo;

    /** The Daily Pay Structure and its row as the class found it, put back at the end. */
    private UUID dailyStructureId;
    private Map<String, Object> dailyStructureRow;
    /** The ids already in each child table before the class's version: every other row is the version's. */
    private final Map<String, Set<UUID>> childIdsBefore = new LinkedHashMap<>();
    /** The newer Daily version the move goes to, active from {@link #moveDate}. */
    private UUID targetVersionId;
    private int targetVersionNo;
    private LocalDate moveDate;

    @BeforeAll
    void createData() {
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        today = LocalDate.now(clock);
        String unique = unique();
        superAdminId = adminUsers.save(new AdminUser("pay-change-api-it-" + unique, "pay-change-api-it-" + unique
                + "@example.com", passwordEncoder.encode("Whatever@123"), SUPER_ADMIN_NAME, null, true, false))
                .getId();
        viewerId = adminUsers.save(new AdminUser("pay-change-api-viewer-" + unique, "pay-change-api-viewer-" + unique
                + "@example.com", passwordEncoder.encode("Whatever@123"), "Pay Change API Viewer", null, false,
                false)).getId();

        fx = new CreditTestFixture(webApplicationContext);
        fx.createMasterData();
        Company company = fx.company();
        vacancy = fx.assign(fx.newWorker(), company, VacancyType.DAILY, PAY_RATE, today, today.plusDays(10_000), false,
                null, null, false);
        vacancyCode = jdbc.queryForObject("SELECT vacancy_code FROM vacancy WHERE id = ?", String.class,
                vacancy.vacancyId());
        companyName = jdbc.queryForObject("SELECT name FROM company WHERE id = ?", String.class, company.id());
        Map<String, Object> from = jdbc.queryForMap("SELECT v.id, v.version_no FROM vacancy_pay_structure p "
                + "JOIN pay_structure_version v ON v.id = p.pay_structure_version_id WHERE p.vacancy_id = ?",
                vacancy.vacancyId());
        fromVersionId = (UUID) from.get("id");
        fromVersionNo = ((Number) from.get("version_no")).intValue();

        activateTargetVersion();
    }

    @AfterEach
    void deleteTheTestsChanges() {
        try {
            if (vacancy != null) {
                deleteChangesOf(vacancy.vacancyId());
            }
        } finally {
            SecurityContextHolder.clearContext();
            TestSecurityContextHolder.clearContext();
        }
    }

    @AfterAll
    void deleteData() {
        try {
            if (vacancy != null) {
                deleteChangesOf(vacancy.vacancyId());
            }
        } finally {
            try {
                removeTargetVersion();
            } finally {
                try {
                    if (fx != null) {
                        try {
                            fx.cleanUp();
                        } finally {
                            fx.deleteMasterData();
                        }
                    }
                } finally {
                    for (UUID admin : new UUID[] {superAdminId, viewerId}) {
                        if (admin != null) {
                            jdbc.update("DELETE FROM admin_user WHERE id = ?", admin);
                        }
                    }
                }
            }
        }
    }

    // ================================================================================================== who

    /**
     * Every endpoint is for a Super Admin only: an admin who may view vacancies is refused on each, before anything
     * is checked or saved. The bodies are valid, because a body's own validation runs before the Super Admin check.
     */
    @Test
    void everyEndpoint_refusesAnAdminWhoIsNotASuperAdmin() throws Exception {
        for (MockHttpServletRequestBuilder request : everyEndpoint()) {
            mvc.perform(request.with(viewer()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        }

        JsonNode terms = data(get(payTerms(vacancy.vacancyId())), viewer());
        assertThat(text(terms, "vacancyId")).as("the same token reads the vacancy's pay terms")
                .isEqualTo(vacancy.vacancyId().toString());
        assertThat(changeRows()).as("nothing saved").isZero();
    }

    @Test
    void everyEndpoint_needsASignedInAdmin() throws Exception {
        for (MockHttpServletRequestBuilder request : everyEndpoint()) {
            mvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
        }
        assertThat(changeRows()).isZero();
    }

    // ================================================================================================== 400s

    /**
     * A request missing what it needs is refused by its own validation, as a Super Admin sends it: 400
     * {@code VALIDATION_ERROR} with exactly the field to fix. A type move that names a vacancy passes that validation
     * and gets the service's own 400.
     */
    @Test
    void incompleteRequests_are400ValidationErrors_namingTheFieldToFix() throws Exception {
        UUID anyComponent = UUID.randomUUID();
        LocalDate date = today.plusDays(30);
        String tooLong = "x".repeat(501);
        List<Map<String, Object>> oneValue = List.of(value(anyComponent, new BigDecimal("3"), null));

        assertValidationError(json(post(MOVE_PREVIEW), move(null, vacancy.vacancyId(), moveDate, null)), "scope");
        assertValidationError(json(post(MOVE), move("VACANCY", vacancy.vacancyId(), null, "A reason")),
                "effectiveFrom");
        assertValidationError(json(post(breakLockPreview(vacancy.vacancyId())), lockBreak(null, null, oneValue)),
                "effectiveFrom");
        assertValidationError(json(post(breakLock(vacancy.vacancyId())), lockBreak(date, "A reason", List.of())),
                "values");
        assertValidationError(json(post(breakLockPreview(vacancy.vacancyId())), lockBreak(date, null,
                List.of(value(anyComponent, new BigDecimal("3"), 25)))), "values[0].startsAfterHours");
        assertValidationError(json(post(MOVE), move("VACANCY", vacancy.vacancyId(), moveDate, tooLong)), "reason");
        assertValidationError(json(post(breakLock(vacancy.vacancyId())), lockBreak(date, tooLong, oneValue)),
                "reason");
        assertValidationError(json(post(cancel(UUID.randomUUID())), cancelBody(tooLong)), "reason");

        JsonNode shape = error(json(post(MOVE_PREVIEW), move("TYPE", vacancy.vacancyId(), moveDate, null)),
                superAdmin(), 400);
        assertThat(text(shape, "code")).isEqualTo("VALIDATION_ERROR");
        assertThat(text(shape, "message")).isEqualTo("Send vacancyId for scope VACANCY, and none for scope TYPE.");

        assertThat(changeRows()).as("nothing saved").isZero();
    }

    // ================================================================================================== a move

    /**
     * One vacancy moved to the newer Daily version, through every step the screen takes: preview, save, read the
     * change (and the vacancy's pay terms), cancel. Each answer is checked field by field against what the frontend
     * reads; empty values are left out of the JSON, so a SAVED change has no cancel fields.
     */
    @Test
    void aMove_isPreviewedSavedReadAndCancelled_withTheJsonTheFrontendReads() throws Exception {
        JsonNode preview = data(json(post(MOVE_PREVIEW), move("VACANCY", vacancy.vacancyId(), moveDate, null)),
                superAdmin());

        assertThat(fieldsOf(preview)).containsExactlyInAnyOrder("kind", "scope", "effectiveFrom", "target", "impact",
                "money", "toChange", "skipped", "workersToNotify", "skippedByReason", "vacancies", "vacanciesCut",
                "notes");
        assertThat(text(preview, "kind")).isEqualTo("MOVE");
        assertThat(text(preview, "scope")).isEqualTo("VACANCY");
        assertThat(text(preview, "effectiveFrom")).isEqualTo(moveDate.toString());
        JsonNode target = preview.path("target");
        assertThat(fieldsOf(target)).containsExactlyInAnyOrder("payStructureVersionId", "vacancyType", "versionNo",
                "versionEffectiveFrom");
        assertThat(text(target, "payStructureVersionId")).isEqualTo(targetVersionId.toString());
        assertThat(text(target, "vacancyType")).isEqualTo("DAILY");
        assertThat(number(target, "versionNo")).isEqualTo(targetVersionNo);
        assertThat(text(target, "versionEffectiveFrom")).isEqualTo(moveDate.toString());
        JsonNode impact = preview.path("impact");
        assertThat(fieldsOf(impact)).containsExactlyInAnyOrder("countedOn", "scope", "vacancies", "workers",
                "companies", "companiesNotified", "topCompanies", "notes");
        assertThat(text(impact, "countedOn")).isEqualTo(moveDate.toString());
        assertThat(text(impact, "scope")).isEqualTo(PAY_CHANGE_SCOPE);
        assertThat(number(impact, "vacancies")).isOne();
        assertThat(number(impact, "workers")).isOne();
        assertThat(number(impact, "companies")).isOne();
        assertThat(bool(impact, "companiesNotified")).isTrue();
        assertThat(impact.path("topCompanies").size()).isOne();
        JsonNode topCompany = impact.path("topCompanies").path(0);
        assertThat(fieldsOf(topCompany)).containsExactlyInAnyOrder("companyId", "companyName", "vacancies",
                "workers");
        assertThat(text(topCompany, "companyId")).isEqualTo(vacancy.companyId().toString());
        assertThat(text(topCompany, "companyName")).isEqualTo(companyName);
        JsonNode money = preview.path("money");
        assertThat(fieldsOf(money)).containsExactlyInAnyOrder("companyBillChangePerDay", "workerWagesChangePerDay",
                "vacanciesQuoted", "vacanciesNotQuoted", "notes");
        assertThat(decimal(money, "companyBillChangePerDay")).isNotNull();
        assertThat(decimal(money, "workerWagesChangePerDay")).isNotNull();
        assertThat(number(money, "vacanciesQuoted")).isOne();
        assertThat(number(money, "vacanciesNotQuoted")).isZero();
        List<String> moneyNotes = strings(money, "notes");
        assertThat(moneyNotes).hasSize(1);
        assertThat(moneyNotes.get(0)).startsWith("Per day: ");
        assertThat(number(preview, "toChange")).isOne();
        assertThat(number(preview, "skipped")).isZero();
        assertThat(number(preview, "workersToNotify")).isOne();
        assertThat(preview.path("skippedByReason").isArray()).isTrue();
        assertThat(preview.path("skippedByReason").size()).isZero();
        assertThat(bool(preview, "vacanciesCut")).isFalse();
        assertTheVacancyMoves(preview.path("vacancies"));
        assertThat(strings(preview, "notes")).startsWith(PREVIEW_RECHECK, PREVIEW_WORKERS);
        assertThat(changeRows()).as("a preview saves nothing").isZero();

        String reason = "Move to the newer Daily version (pay change API test)";
        JsonNode saved = data(json(post(MOVE), move("VACANCY", vacancy.vacancyId(), moveDate, reason)), superAdmin());

        assertThat(fieldsOf(saved)).containsExactlyInAnyOrder("changeId", "kind", "scope", "effectiveFrom", "changed",
                "skipped", "skippedByReason", "vacancies", "vacanciesCut", "companiesToNotify", "workersToNotify",
                "notes");
        UUID changeId = uuid(saved, "changeId");
        assertThat(text(saved, "kind")).isEqualTo("MOVE");
        assertThat(text(saved, "scope")).isEqualTo("VACANCY");
        assertThat(text(saved, "effectiveFrom")).isEqualTo(moveDate.toString());
        assertThat(number(saved, "changed")).isOne();
        assertThat(number(saved, "skipped")).isZero();
        assertThat(saved.path("skippedByReason").size()).isZero();
        assertThat(bool(saved, "vacanciesCut")).isFalse();
        assertThat(number(saved, "companiesToNotify")).isOne();
        assertThat(number(saved, "workersToNotify")).isOne();
        assertTheVacancyMoves(saved.path("vacancies"));
        assertThat(strings(saved, "notes")).as("the test profile switches change notices off").containsExactly(
                "Company owners aren't emailed: change notices are switched off.",
                "Workers aren't messaged yet: 1 worker is recorded to tell.");
        assertThat(count("SELECT count(*) FROM vacancy_pay_structure WHERE vacancy_pay_change_id = ? "
                + "AND vacancy_id = ? AND effective_from = ? AND change_kind = 'MOVE' AND pay_structure_version_id = ?",
                changeId, vacancy.vacancyId(), moveDate, targetVersionId))
                .as("one new period from the date, on the newer version").isOne();
        assertThat(count("SELECT count(*) FROM vacancy_pay_change_worker WHERE vacancy_pay_change_id = ? "
                + "AND vacancy_id = ? AND worker_id = ?", changeId, vacancy.vacancyId(), vacancy.workerId()))
                .as("the worker to tell").isOne();

        JsonNode periods = data(get(payTerms(vacancy.vacancyId())), superAdmin()).path("periods");
        assertThat(periods.size()).isEqualTo(2);
        JsonNode inForce = periods.path(0);
        assertThat(text(inForce, "status")).isEqualTo("IN_FORCE");
        assertThat(text(inForce, "changeKind")).isEqualTo("PUBLISH");
        assertThat(text(inForce, "effectiveTo")).as("ends the day before the move").isEqualTo(
                moveDate.minusDays(1).toString());
        JsonNode scheduled = periods.path(1);
        assertThat(text(scheduled, "status")).isEqualTo("SCHEDULED");
        assertThat(text(scheduled, "changeKind")).isEqualTo("MOVE");
        assertThat(text(scheduled, "changeId")).isEqualTo(changeId.toString());
        assertThat(text(scheduled, "effectiveFrom")).isEqualTo(moveDate.toString());
        assertThat(text(scheduled, "payStructureVersionId")).isEqualTo(targetVersionId.toString());
        assertThat(number(scheduled, "versionNo")).isEqualTo(targetVersionNo);

        JsonNode view = data(get(change(changeId)), superAdmin());

        assertThat(fieldsOf(view)).as("a SAVED change has no cancel fields").containsExactlyInAnyOrder("id", "kind",
                "scope", "vacancyType", "vacancyId", "payStructureVersionId", "versionNo", "effectiveFrom", "reason",
                "changedBy", "createdAt", "vacanciesChanged", "vacanciesSkipped", "workersToNotify", "status",
                "details");
        assertThat(text(view, "id")).isEqualTo(changeId.toString());
        assertThat(text(view, "kind")).isEqualTo("MOVE");
        assertThat(text(view, "scope")).isEqualTo("VACANCY");
        assertThat(text(view, "vacancyType")).isEqualTo("DAILY");
        assertThat(text(view, "vacancyId")).isEqualTo(vacancy.vacancyId().toString());
        assertThat(text(view, "payStructureVersionId")).isEqualTo(targetVersionId.toString());
        assertThat(number(view, "versionNo")).isEqualTo(targetVersionNo);
        assertThat(text(view, "effectiveFrom")).isEqualTo(moveDate.toString());
        assertThat(text(view, "reason")).isEqualTo(reason);
        assertActor(view.path("changedBy"), superAdminId);
        assertThat(text(view, "createdAt")).isNotBlank();
        assertThat(number(view, "vacanciesChanged")).isOne();
        assertThat(number(view, "vacanciesSkipped")).isZero();
        assertThat(number(view, "workersToNotify")).isOne();
        assertThat(text(view, "status")).isEqualTo("SAVED");
        JsonNode details = view.path("details");
        assertThat(fieldsOf(details)).containsExactlyInAnyOrder("changed", "skipped");
        assertThat(details.path("skipped").size()).isZero();
        assertThat(details.path("changed").size()).isOne();
        JsonNode changed = details.path("changed").path(0);
        assertThat(fieldsOf(changed)).containsExactlyInAnyOrder("vacancyId", "vacancyCode", "companyId",
                "fromVersionId", "fromVersionNo", "toVersionId", "toVersionNo", "workers", "valueChanges", "warnings");
        assertThat(text(changed, "vacancyId")).isEqualTo(vacancy.vacancyId().toString());
        assertThat(text(changed, "vacancyCode")).isEqualTo(vacancyCode);
        assertThat(text(changed, "companyId")).isEqualTo(vacancy.companyId().toString());
        assertThat(text(changed, "fromVersionId")).isEqualTo(fromVersionId.toString());
        assertThat(number(changed, "fromVersionNo")).isEqualTo(fromVersionNo);
        assertThat(text(changed, "toVersionId")).isEqualTo(targetVersionId.toString());
        assertThat(number(changed, "toVersionNo")).isEqualTo(targetVersionNo);
        assertThat(number(changed, "workers")).isOne();

        String cancelReason = "Saved by mistake (pay change API test)";
        JsonNode cancelled = data(json(post(cancel(changeId)), cancelBody(cancelReason)), superAdmin());

        assertThat(fieldsOf(cancelled)).contains("cancelledAt", "cancelledBy", "cancelReason");
        assertThat(text(cancelled, "id")).isEqualTo(changeId.toString());
        assertThat(text(cancelled, "status")).isEqualTo("CANCELLED");
        assertThat(text(cancelled, "cancelledAt")).isNotBlank();
        assertActor(cancelled.path("cancelledBy"), superAdminId);
        assertThat(text(cancelled, "cancelReason")).isEqualTo(cancelReason);
        assertThat(text(cancelled, "reason")).as("the save's reason stays").isEqualTo(reason);
        assertThat(count("SELECT count(*) FROM vacancy_pay_structure WHERE vacancy_pay_change_id = ?", changeId))
                .as("its period is deleted").isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM vacancy_pay_change WHERE id = ?", String.class, changeId))
                .as("the change row stays").isEqualTo("CANCELLED");
        JsonNode left = data(get(payTerms(vacancy.vacancyId())), superAdmin()).path("periods");
        assertThat(left.size()).isOne();
        assertThat(left.path(0).path("effectiveTo").isMissingNode() || left.path(0).path("effectiveTo").isNull())
                .as("the published terms run until the vacancy ends again").isTrue();

        JsonNode again = error(json(post(cancel(changeId)), cancelBody(cancelReason)), superAdmin(), 422);
        assertThat(text(again, "code")).isEqualTo("BUSINESS_RULE_VIOLATION");
        assertThat(text(again, "message")).isEqualTo("This change is already cancelled.");
    }

    @Test
    void anUnknownChange_is404() throws Exception {
        UUID unknown = UUID.randomUUID();

        JsonNode read = error(get(change(unknown)), superAdmin(), 404);
        assertThat(text(read, "code")).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(text(read, "message")).isEqualTo("No pay terms change " + unknown + ".");
        JsonNode cancelled = error(json(post(cancel(unknown)), cancelBody("Not there")), superAdmin(), 404);
        assertThat(text(cancelled, "code")).isEqualTo("RESOURCE_NOT_FOUND");
    }

    /**
     * The previews' {@code impact} is documented as {@code ChangeImpactResponse}, the type every 2d preview's
     * {@code impact} has: the service's own records never become undocumented schemas of their own (springdoc names a
     * schema by its simple class name, so they could also clash with another module's records).
     */
    @Test
    void theOpenApiDocument_documentsThePreviewsImpactAsTheSharedImpactType() throws Exception {
        String apiDocs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        JsonNode schemas = JSON.readTree(apiDocs).path("components").path("schemas");

        assertThat(schemas.path("PayChangePreviewResponse").path("properties").path("impact").toString())
                .as("a $ref, or an allOf holding it").contains("\"#/components/schemas/ChangeImpactResponse\"");
        assertThat(schemas.has("ChangeImpactView")).isFalse();
        assertThat(schemas.has("CompanyCount")).isFalse();
    }

    // ================================================================================================== a lock break

    /**
     * A lock break preview of Overtime Pay (the Daily seed's breakable value, read from the vacancy's pay terms as the
     * screen reads it): one changing row on the vacancy's own version, with the value it changes, no target, and
     * nothing saved.
     */
    @Test
    void aLockBreakPreview_showsTheValueItChanges_andSavesNothing() throws Exception {
        JsonNode periods = data(get(payTerms(vacancy.vacancyId())), superAdmin()).path("periods");
        JsonNode overtime = null;
        for (JsonNode candidate : periods.path(periods.size() - 1).path("values")) {
            if (candidate.path("breakable").isBoolean() && candidate.path("breakable").booleanValue()
                    && candidate.path("startsAfterMin").isNumber()) {
                overtime = candidate;
            }
        }
        assertThat(overtime).as("the Daily seed's Overtime Pay is breakable: %s", periods).isNotNull();
        BigDecimal current = decimal(overtime, "value");
        BigDecimal newValue = current.compareTo(decimal(overtime, "companyMax")) == 0
                ? decimal(overtime, "companyMin") : decimal(overtime, "companyMax");
        assertThat(newValue).as("Overtime Pay's limits leave room for another value").isNotEqualByComparingTo(current);
        UUID componentId = uuid(overtime, "componentId");
        LocalDate date = today.plusDays(30);

        JsonNode preview = data(json(post(breakLockPreview(vacancy.vacancyId())), lockBreak(date, null,
                List.of(value(componentId, newValue, null)))), superAdmin());

        assertThat(fieldsOf(preview)).as("a lock break names no target version").doesNotContain("target")
                .contains("kind", "scope", "effectiveFrom", "impact", "money", "toChange", "vacancies", "notes");
        assertThat(text(preview, "kind")).isEqualTo("LOCK_BREAK");
        assertThat(text(preview, "scope")).isEqualTo("VACANCY");
        assertThat(text(preview, "effectiveFrom")).isEqualTo(date.toString());
        assertThat(number(preview, "toChange")).isOne();
        JsonNode row = preview.path("vacancies").path(0);
        assertThat(text(row, "outcome")).isEqualTo("CHANGE");
        assertThat(number(row, "fromVersionNo")).isEqualTo(fromVersionNo);
        assertThat(number(row, "toVersionNo")).as("the same version").isEqualTo(fromVersionNo);
        assertThat(row.path("valueChanges").size()).isOne();
        JsonNode change = row.path("valueChanges").path(0);
        assertThat(fieldsOf(change)).contains("componentId", "name", "unitLabel", "before", "after", "reason");
        assertThat(text(change, "componentId")).isEqualTo(componentId.toString());
        assertThat(text(change, "name")).isEqualTo(text(overtime, "name"));
        assertThat(decimal(change, "before")).isEqualByComparingTo(current);
        assertThat(decimal(change, "after")).isEqualByComparingTo(newValue);
        assertThat(text(change, "reason")).isEqualTo("BROKEN");
        assertThat(changeRows()).as("a preview saves nothing").isZero();
    }

    // ================================================================================================== helpers

    /** The vacancy's row in a preview or a result: it moves from the version in force today to the newer one. */
    private void assertTheVacancyMoves(JsonNode rows) {
        assertThat(rows.isArray()).as("a list: %s", rows).isTrue();
        assertThat(rows.size()).isOne();
        JsonNode row = rows.path(0);
        assertThat(fieldsOf(row)).as("a changing row has no skip fields").containsExactlyInAnyOrder("vacancyId",
                "vacancyCode", "companyId", "companyName", "workers", "fromVersionNo", "toVersionNo", "outcome",
                "valueChanges", "blocks", "warnings");
        assertThat(text(row, "vacancyId")).isEqualTo(vacancy.vacancyId().toString());
        assertThat(text(row, "vacancyCode")).isEqualTo(vacancyCode);
        assertThat(text(row, "companyId")).isEqualTo(vacancy.companyId().toString());
        assertThat(text(row, "companyName")).isEqualTo(companyName);
        assertThat(number(row, "workers")).isOne();
        assertThat(number(row, "fromVersionNo")).isEqualTo(fromVersionNo);
        assertThat(number(row, "toVersionNo")).isEqualTo(targetVersionNo);
        assertThat(text(row, "outcome")).isEqualTo("CHANGE");
        assertThat(row.path("valueChanges").isArray()).isTrue();
        assertThat(row.path("blocks").isArray()).isTrue();
        assertThat(row.path("blocks").size()).isZero();
        assertThat(row.path("warnings").isArray()).isTrue();
    }

    /** The Super Admin as an actor: {@code {id, name, userType}}. */
    private void assertActor(JsonNode actor, UUID adminId) {
        assertThat(fieldsOf(actor)).containsExactlyInAnyOrder("id", "name", "userType");
        assertThat(text(actor, "id")).isEqualTo(adminId.toString());
        assertThat(text(actor, "name")).isEqualTo(SUPER_ADMIN_NAME);
        assertThat(text(actor, "userType")).isEqualTo("ADMIN");
    }

    /** 400 {@code VALIDATION_ERROR} from the request's validation, with {@code field} as the only field to fix. */
    private void assertValidationError(MockHttpServletRequestBuilder request, String field) throws Exception {
        JsonNode error = error(request, superAdmin(), 400);
        assertThat(text(error, "code")).isEqualTo("VALIDATION_ERROR");
        assertThat(text(error, "message")).isEqualTo("Request validation failed");
        List<String> fields = new ArrayList<>();
        for (JsonNode problem : error.path("fieldErrors")) {
            fields.add(text(problem, "field"));
        }
        assertThat(fields).as("the field to fix, in %s", error).containsExactly(field);
    }

    /** One valid request to each of the six endpoints (new builders each time: {@code with} changes a builder). */
    private List<MockHttpServletRequestBuilder> everyEndpoint() {
        UUID anyChange = UUID.randomUUID();
        Map<String, Object> moveBody = move("VACANCY", vacancy.vacancyId(), moveDate, "A reason");
        Map<String, Object> lockBreakBody = lockBreak(today.plusDays(30), "A reason",
                List.of(value(UUID.randomUUID(), new BigDecimal("3"), 2)));
        return List.of(
                json(post(MOVE_PREVIEW), moveBody),
                json(post(MOVE), moveBody),
                json(post(breakLockPreview(vacancy.vacancyId())), lockBreakBody),
                json(post(breakLock(vacancy.vacancyId())), lockBreakBody),
                get(change(anyChange)),
                json(post(cancel(anyChange)), cancelBody("A reason")));
    }

    /**
     * Activates a copy of the Daily Pay Structure's latest version from {@link #moveDate}, signed in as the Super
     * Admin (Activate records who activated). The structure row and the child tables' ids are kept first, so
     * {@link #removeTargetVersion} can put everything back.
     */
    private void activateTargetVersion() {
        dailyStructureId = structures.findByVacancyTypeAndCompanyIdIsNullAndVacancyIdIsNull(PayStructureType.DAILY)
                .orElseThrow(() -> new IllegalStateException("No Daily Pay Structure (V69 seeds it)")).getId();
        dailyStructureRow = new LinkedHashMap<>(jdbc.queryForMap("SELECT * FROM pay_structure WHERE id = ?",
                dailyStructureId));
        for (String table : CHILD_TABLES) {
            childIdsBefore.put(table, new HashSet<>(jdbc.queryForList("SELECT id FROM " + table, UUID.class)));
        }
        LocalDate latestStart = jdbc.queryForObject("SELECT max(effective_from) FROM pay_structure_version "
                + "WHERE pay_structure_id = ? AND state = 'ACTIVE'", LocalDate.class, dailyStructureId);
        LocalDate earliest = today.plusDays(45);
        moveDate = latestStart == null || latestStart.isBefore(earliest) ? earliest : latestStart.plusDays(1);
        asSuperAdmin(() -> {
            PayStructureVersionView draft = draftService.startDraft(dailyStructureId, revision()).draft();
            targetVersionId = draft.versionId();
            targetVersionNo = draft.versionNo();
            draftService.activate(dailyStructureId, moveDate, "Pay terms change API test", revision());
        });
    }

    /** Deletes the class's version (every child-table row that wasn't there before) and puts the structure row back. */
    private void removeTargetVersion() {
        if (dailyStructureRow == null) {
            return;
        }
        for (String table : CHILD_TABLES) {
            Set<UUID> before = childIdsBefore.get(table);
            if (before == null) {
                continue;
            }
            for (UUID id : jdbc.queryForList("SELECT id FROM " + table, UUID.class)) {
                if (!before.contains(id)) {
                    jdbc.update("DELETE FROM " + table + " WHERE id = ?", id);
                }
            }
        }
        List<String> columns = dailyStructureRow.keySet().stream().filter(c -> !c.equals("id")).toList();
        String sql = "UPDATE pay_structure SET " + columns.stream().map(c -> c + " = ?")
                .collect(Collectors.joining(", ")) + " WHERE id = ?";
        Object[] args = Stream.concat(columns.stream().map(dailyStructureRow::get), Stream.of(dailyStructureId))
                .toArray();
        jdbc.update(sql, args);
    }

    /**
     * Deletes every pay terms change that touched the vacancy or moved to the class's version, children first: the
     * workers to tell, the change's periods (with their values), then the change row (V89's keys are RESTRICT, and
     * the fixture's clean-up doesn't know these tables).
     */
    private void deleteChangesOf(UUID vacancyId) {
        Set<UUID> changeIds = new LinkedHashSet<>();
        changeIds.addAll(jdbc.queryForList("SELECT id FROM vacancy_pay_change WHERE vacancy_id = ?", UUID.class,
                vacancyId));
        changeIds.addAll(jdbc.queryForList("SELECT vacancy_pay_change_id FROM vacancy_pay_structure "
                + "WHERE vacancy_id = ? AND vacancy_pay_change_id IS NOT NULL", UUID.class, vacancyId));
        changeIds.addAll(jdbc.queryForList("SELECT vacancy_pay_change_id FROM vacancy_pay_change_worker "
                + "WHERE vacancy_id = ?", UUID.class, vacancyId));
        if (targetVersionId != null) {
            changeIds.addAll(jdbc.queryForList("SELECT id FROM vacancy_pay_change WHERE pay_structure_version_id = ?",
                    UUID.class, targetVersionId));
        }
        for (UUID changeId : changeIds) {
            jdbc.update("DELETE FROM vacancy_pay_change_worker WHERE vacancy_pay_change_id = ?", changeId);
            jdbc.update("DELETE FROM vacancy_pay_component_value WHERE vacancy_pay_structure_id IN "
                    + "(SELECT id FROM vacancy_pay_structure WHERE vacancy_pay_change_id = ?)", changeId);
            jdbc.update("DELETE FROM vacancy_pay_structure WHERE vacancy_pay_change_id = ?", changeId);
            jdbc.update("DELETE FROM vacancy_pay_change WHERE id = ?", changeId);
        }
    }

    private long revision() {
        return structures.findById(dailyStructureId).orElseThrow().revision();
    }

    /** A JWT for the Super Admin in this thread's SecurityContext while {@code action} runs (service calls). */
    private void asSuperAdmin(Runnable action) {
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(superAdminId.toString())
                .claim("super_admin", true)
                .claim("authorities", List.of(SUPER_ADMIN))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(jwtAuthenticationConverter.convert(jwt));
        try {
            action.run();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private RequestPostProcessor superAdmin() {
        return admin(superAdminId, true, SUPER_ADMIN);
    }

    private RequestPostProcessor viewer() {
        return admin(viewerId, false, VACANCY_VIEW);
    }

    /** A request signed in as a real admin row, with its current security version (the session filter checks it). */
    private RequestPostProcessor admin(UUID adminId, boolean isSuperAdmin, String... authorities) {
        Integer securityVersion = jdbc.queryForObject("SELECT security_version FROM admin_user WHERE id = ?",
                Integer.class, adminId);
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(adminId.toString())
                .claim("sv", securityVersion)
                .claim("super_admin", isSuperAdmin)
                .claim("authorities", List.of(authorities))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        return SecurityMockMvcRequestPostProcessors.authentication(jwtAuthenticationConverter.convert(jwt));
    }

    /** Sends {@code request} as {@code who}, expects 200 with the success envelope, and returns its {@code data}. */
    private JsonNode data(MockHttpServletRequestBuilder request, RequestPostProcessor who) throws Exception {
        MvcResult result = mvc.perform(request.with(who)).andReturn();
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as("the status of %s", content).isEqualTo(200);
        JsonNode body = JSON.readTree(content);
        assertThat(bool(body, "success")).isTrue();
        return body.path("data");
    }

    /** Sends {@code request} as {@code who}, expects {@code httpStatus} with the error envelope, returns its error. */
    private JsonNode error(MockHttpServletRequestBuilder request, RequestPostProcessor who, int httpStatus)
            throws Exception {
        MvcResult result = mvc.perform(request.with(who)).andReturn();
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as("the status of %s", content).isEqualTo(httpStatus);
        JsonNode body = JSON.readTree(content);
        assertThat(bool(body, "success")).isFalse();
        return body.path("error");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Map<String, Object> body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
    }

    /** A move body to the class's version; a {@code null} is left out, as a client that doesn't send it. */
    private Map<String, Object> move(String scope, UUID vacancyId, LocalDate effectiveFrom, String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        putIfSent(body, "scope", scope);
        putIfSent(body, "vacancyId", vacancyId);
        putIfSent(body, "payStructureVersionId", targetVersionId);
        putIfSent(body, "effectiveFrom", effectiveFrom);
        putIfSent(body, "reason", reason);
        return body;
    }

    private static Map<String, Object> lockBreak(LocalDate effectiveFrom, String reason,
                                                 List<Map<String, Object>> values) {
        Map<String, Object> body = new LinkedHashMap<>();
        putIfSent(body, "effectiveFrom", effectiveFrom);
        putIfSent(body, "reason", reason);
        body.put("values", values);
        return body;
    }

    private static Map<String, Object> value(UUID componentId, BigDecimal value, Integer startsAfterHours) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("componentId", componentId.toString());
        body.put("value", value);
        if (startsAfterHours != null) {
            body.put("startsAfterHours", startsAfterHours);
        }
        return body;
    }

    private static Map<String, Object> cancelBody(String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reason", reason);
        return body;
    }

    private static void putIfSent(Map<String, Object> body, String field, Object value) {
        if (value != null) {
            body.put(field, value.toString());
        }
    }

    private static String breakLock(UUID vacancyId) {
        return BASE + "/" + vacancyId + "/pay-terms/break-lock";
    }

    private static String breakLockPreview(UUID vacancyId) {
        return breakLock(vacancyId) + "/preview";
    }

    private static String payTerms(UUID vacancyId) {
        return BASE + "/" + vacancyId + "/pay-terms";
    }

    private static String change(UUID changeId) {
        return CHANGES + changeId;
    }

    private static String cancel(UUID changeId) {
        return CHANGES + changeId + "/cancel";
    }

    /** The changes saved for the class's vacancy. */
    private int changeRows() {
        return count("SELECT count(*) FROM vacancy_pay_change WHERE vacancy_id = ?", vacancy.vacancyId());
    }

    /** The names of the fields {@code node} carries a value for (an empty value is left out of the JSON). */
    private static Set<String> fieldsOf(JsonNode node) {
        assertThat(node.isObject()).as("a JSON object: %s", node).isTrue();
        Set<String> names = new TreeSet<>();
        for (String name : node.propertyNames()) {
            if (!node.path(name).isNull()) {
                names.add(name);
            }
        }
        return names;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isString()).as("%s is a string in %s", field, node).isTrue();
        return value.stringValue();
    }

    private static UUID uuid(JsonNode node, String field) {
        return UUID.fromString(text(node, field));
    }

    private static int number(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isIntegralNumber()).as("%s is a whole number in %s", field, node).isTrue();
        return value.intValue();
    }

    private static BigDecimal decimal(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isNumber()).as("%s is a number in %s", field, node).isTrue();
        return value.decimalValue();
    }

    private static boolean bool(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isBoolean()).as("%s is true or false in %s", field, node).isTrue();
        return value.booleanValue();
    }

    private static List<String> strings(JsonNode node, String field) {
        JsonNode array = node.path(field);
        assertThat(array.isArray()).as("%s is a list in %s", field, node).isTrue();
        List<String> values = new ArrayList<>();
        for (JsonNode item : array) {
            assertThat(item.isString()).as("a string in %s", array).isTrue();
            values.add(item.stringValue());
        }
        return values;
    }

    private int count(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
