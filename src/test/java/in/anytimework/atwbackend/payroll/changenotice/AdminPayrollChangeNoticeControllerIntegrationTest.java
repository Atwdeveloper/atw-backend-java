package in.anytimework.atwbackend.payroll.changenotice;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The admin read API of the payroll change notices ({@code /api/v1/admin/payroll/change-notices}, payroll redesign
 * step 2d) through the real HTTP stack: the list newest first by default, its filters and sort, a notice with the
 * companies it told (by company name), 404 for an unknown notice, 403 without {@code payroll.setup_view}, the detail
 * (which shows the owners' emails) 403 without {@code company.view} too while the list (which shows none) needs only
 * {@code payroll.setup_view}, and 401 without a token.
 *
 * <p>The notices, their recipients and the two companies they point at are written with plain SQL (what the service
 * writes is proven by {@code ChangeNoticeServiceIntegrationTest}); their dates are far in the future and their creation
 * times the newest, so they lead the lists this test reads. The caller is an admin of its own, not a super admin,
 * signed in with a token that carries only the permissions a test names. Everything is committed and deleted at the
 * end.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminPayrollChangeNoticeControllerIntegrationTest {

    private static final String BASE = ApiVersions.V1 + "/admin/payroll/change-notices";
    private static final String SETUP_VIEW = "payroll.setup_view";
    private static final String COMPANY_VIEW = "company.view";
    private static final JsonMapper JSON = JsonMapper.builder().build();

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

    private MockMvc mvc;
    private UUID adminId;
    private UUID industryId;
    private UUID alpha;
    private UUID zeta;
    private String alphaName;
    private String zetaName;
    /**
     * Oldest first: a statutory CHANGE, a minimum wage REMINDER, a setting WITHDRAWN (still PENDING), a late
     * CHANGE.
     */
    private final List<UUID> noticeIds = new ArrayList<>();
    private UUID statutoryChange;
    private UUID statutorySource;
    private UUID reminder;
    private UUID withdrawal;
    private UUID lateChange;

    @BeforeAll
    void createData() {
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        String unique = unique();
        adminId = adminUsers.save(new AdminUser("change-notice-it-" + unique, "change-notice-it-" + unique
                + "@example.com", passwordEncoder.encode("Whatever@123"), "Change Notice IT", null, false, false))
                .getId();
        industryId = UUID.randomUUID();
        jdbc.update("INSERT INTO industry (id, name, code) VALUES (?, ?, ?)", industryId,
                "Change Notice IT Industry " + unique, "CNIT" + unique);
        alphaName = "Alpha Change Notice IT " + unique;
        zetaName = "Zeta Change Notice IT " + unique;
        zeta = company("CNZ" + unique, zetaName);
        alpha = company("CNA" + unique, alphaName);

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        statutorySource = UUID.randomUUID();
        statutoryChange = notice("STATUTORY_VERSION", statutorySource, "CHANGE", LocalDate.of(2199, 4, 1), false,
                "Statutory change: ESIC", "DONE", 2, "Queued 2 emails.", now.minusSeconds(4), now.minusSeconds(4));
        reminder = notice("MINIMUM_WAGE_RATE", UUID.randomUUID(), "REMINDER", LocalDate.of(2199, 5, 1), false,
                "Minimum wage change: Rajasthan · Unskilled", "DONE", 1, "Queued 1 email.", now.minusSeconds(3),
                now.minusSeconds(3));
        withdrawal = notice("PAYROLL_SETTING", UUID.randomUUID(), "WITHDRAWN", LocalDate.of(2199, 6, 1), false,
                "Payroll setting change: GST", "PENDING", 0, null, now.minusSeconds(2), null);
        lateChange = notice("MINIMUM_WAGE_RATE", UUID.randomUUID(), "CHANGE", LocalDate.of(2199, 3, 1), true,
                "Minimum wage change: Rajasthan · Skilled", "DONE", 0, "No running vacancy is affected: no company "
                        + "to tell.", now.minusSeconds(1), now.minusSeconds(1));
        recipient(statutoryChange, zeta, zetaName, "owner@zeta.example", 1, now.minusSeconds(4));
        recipient(statutoryChange, alpha, alphaName, "owner@alpha.example", 3, now.minusSeconds(4));
        recipient(reminder, alpha, alphaName, "owner@alpha.example", 2, now.minusSeconds(3));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        TestSecurityContextHolder.clearContext();
    }

    @AfterAll
    void deleteData() {
        for (UUID id : noticeIds) {
            jdbc.update("DELETE FROM payroll_change_notice_recipient WHERE notice_id = ?", id);
            jdbc.update("DELETE FROM payroll_change_notice WHERE id = ?", id);
        }
        for (UUID company : new UUID[] {alpha, zeta}) {
            if (company != null) {
                jdbc.update("DELETE FROM company WHERE id = ?", company);
            }
        }
        if (industryId != null) {
            jdbc.update("DELETE FROM industry WHERE id = ?", industryId);
        }
        if (adminId != null) {
            jdbc.update("DELETE FROM admin_user WHERE id = ?", adminId);
        }
    }

    // ===================================================================================================== list

    @Test
    void list_isNewestFirst_withEveryField_andLeavesOutWhatDoesntApply() throws Exception {
        JsonNode page = data(get(BASE).param("size", "500"), admin(SETUP_VIEW));

        List<JsonNode> mine = mine(page.path("content"));
        assertThat(ids(mine)).containsExactly(lateChange, withdrawal, reminder, statutoryChange);

        JsonNode change = mine.get(3);
        assertThat(text(change, "sourceKind")).isEqualTo("STATUTORY_VERSION");
        assertThat(text(change, "sourceId")).isEqualTo(statutorySource.toString());
        assertThat(text(change, "noticeKind")).isEqualTo("CHANGE");
        assertThat(text(change, "title")).isEqualTo("Statutory change: ESIC");
        assertThat(text(change, "effectiveFrom")).isEqualTo("2199-04-01");
        assertThat(change.path("lateNotice").booleanValue()).isFalse();
        assertThat(text(change, "status")).isEqualTo("DONE");
        assertThat(change.path("companiesNotified").intValue()).isEqualTo(2);
        assertThat(text(change, "lastSummary")).isEqualTo("Queued 2 emails.");
        assertThat(change.path("createdAt").isString()).isTrue();
        assertThat(change.path("completedAt").isString()).isTrue();
        assertThat(change.has("recipients")).as("the list carries no recipients").isFalse();

        JsonNode pending = mine.get(1);
        assertThat(text(pending, "status")).isEqualTo("PENDING");
        assertThat(pending.path("companiesNotified").intValue()).isZero();
        assertThat(pending.has("completedAt")).as("not gone out yet").isFalse();
        assertThat(pending.has("lastSummary")).as("never run").isFalse();

        assertThat(mine.get(0).path("lateNotice").booleanValue()).isTrue();
    }

    @Test
    void list_filtersByChangeKindAndNoticeKind() throws Exception {
        assertThat(ids(mine(data(get(BASE).param("sourceKind", "MINIMUM_WAGE_RATE").param("size", "500"),
                admin(SETUP_VIEW)).path("content")))).containsExactly(lateChange, reminder);
        assertThat(ids(mine(data(get(BASE).param("noticeKind", "CHANGE").param("size", "500"),
                admin(SETUP_VIEW)).path("content")))).containsExactly(lateChange, statutoryChange);
        assertThat(ids(mine(data(get(BASE).param("sourceKind", "MINIMUM_WAGE_RATE").param("noticeKind", "CHANGE")
                .param("size", "500"), admin(SETUP_VIEW)).path("content")))).containsExactly(lateChange);
        assertThat(ids(mine(data(get(BASE).param("noticeKind", "WITHDRAWN").param("size", "500"),
                admin(SETUP_VIEW)).path("content")))).containsExactly(withdrawal);
    }

    @Test
    void list_sortsByTheDateTheChangeStarts_andRefusesAnUnknownSort() throws Exception {
        assertThat(ids(mine(data(get(BASE).param("sort", "effectiveFrom,desc").param("size", "500"),
                admin(SETUP_VIEW)).path("content"))))
                .containsExactly(withdrawal, reminder, statutoryChange, lateChange);

        mvc.perform(get(BASE).param("sort", "sourceId").with(admin(SETUP_VIEW)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    // =================================================================================================== detail

    @Test
    void detail_listsTheCompaniesTold_byCompanyName() throws Exception {
        JsonNode detail = data(get(BASE + "/" + statutoryChange), admin(SETUP_VIEW, COMPANY_VIEW));

        assertThat(text(detail, "id")).isEqualTo(statutoryChange.toString());
        assertThat(text(detail, "noticeKind")).isEqualTo("CHANGE");
        assertThat(detail.path("companiesNotified").intValue()).isEqualTo(2);
        JsonNode recipients = detail.path("recipients");
        assertThat(recipients.size()).isEqualTo(2);
        JsonNode firstTold = recipients.get(0);
        assertThat(text(firstTold, "companyId")).isEqualTo(alpha.toString());
        assertThat(text(firstTold, "companyName")).isEqualTo(alphaName);
        assertThat(text(firstTold, "email")).isEqualTo("owner@alpha.example");
        assertThat(firstTold.path("vacancyCount").intValue()).isEqualTo(3);
        assertThat(firstTold.path("queuedAt").isString()).isTrue();
        JsonNode secondTold = recipients.get(1);
        assertThat(text(secondTold, "companyId")).isEqualTo(zeta.toString());
        assertThat(text(secondTold, "companyName")).isEqualTo(zetaName);
        assertThat(text(secondTold, "email")).isEqualTo("owner@zeta.example");
        assertThat(secondTold.path("vacancyCount").intValue()).isEqualTo(1);
    }

    @Test
    void detail_ofANoticeThatToldNobody_hasAnEmptyList() throws Exception {
        JsonNode detail = data(get(BASE + "/" + withdrawal), admin(SETUP_VIEW, COMPANY_VIEW));

        assertThat(text(detail, "status")).isEqualTo("PENDING");
        assertThat(detail.path("recipients").isArray()).isTrue();
        assertThat(detail.path("recipients").size()).isZero();
    }

    @Test
    void detail_ofAnUnknownNotice_is404() throws Exception {
        mvc.perform(get(BASE + "/" + UUID.randomUUID()).with(admin(SETUP_VIEW, COMPANY_VIEW)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("RESOURCE_NOT_FOUND"));
    }

    // ============================================================================================ who may read

    @Test
    void withoutTheSetupViewPermission_bothAreForbidden() throws Exception {
        for (String path : List.of(BASE, BASE + "/" + statutoryChange)) {
            mvc.perform(get(path).with(admin("payroll.view_credits")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        }
    }

    /**
     * The detail shows the company owners' emails, which otherwise only {@code company.view} shows (on the company
     * screens), so it needs that permission as well as {@code payroll.setup_view}; the list shows no email and needs
     * only {@code payroll.setup_view}.
     */
    @Test
    void theDetail_needsCompanyViewToo_theListDoesnt() throws Exception {
        for (RequestPostProcessor who : List.of(admin(SETUP_VIEW), admin(COMPANY_VIEW))) {
            mvc.perform(get(BASE + "/" + statutoryChange).with(who))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        }

        JsonNode detail = data(get(BASE + "/" + statutoryChange), admin(SETUP_VIEW, COMPANY_VIEW));
        assertThat(text(detail.path("recipients").get(0), "email")).isEqualTo("owner@alpha.example");

        List<JsonNode> mine = mine(data(get(BASE).param("size", "500"), admin(SETUP_VIEW)).path("content"));
        assertThat(ids(mine)).containsExactly(lateChange, withdrawal, reminder, statutoryChange);
        assertThat(mine).as("the list shows no email").noneMatch(row -> row.has("email") || row.has("recipients")
                || row.toString().contains("owner@"));
    }

    @Test
    void withoutAToken_bothAreUnauthenticated() throws Exception {
        for (String path : List.of(BASE, BASE + "/" + statutoryChange)) {
            mvc.perform(get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
        }
    }

    // ================================================================================================= helpers

    private UUID company(String code, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO company (id, company_code, name, industry_id) VALUES (?, ?, ?, ?)", id, code, name,
                industryId);
        return id;
    }

    private UUID notice(String sourceKind, UUID sourceId, String noticeKind, LocalDate effectiveFrom,
                        boolean lateNotice, String title, String status, int companiesNotified, String lastSummary,
                        Instant createdAt, Instant completedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO payroll_change_notice (id, source_kind, source_id, notice_kind, effective_from, "
                        + "late_notice, title, status, companies_notified, last_summary, completed_at, created_at, "
                        + "updated_at, created_by, version) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'system', 0)",
                id, sourceKind, sourceId, noticeKind, effectiveFrom, lateNotice, title, status, companiesNotified,
                lastSummary, completedAt == null ? null : Timestamp.from(completedAt), Timestamp.from(createdAt),
                Timestamp.from(createdAt));
        noticeIds.add(id);
        return id;
    }

    private void recipient(UUID noticeId, UUID companyId, String companyName, String email, int vacancyCount,
                           Instant queuedAt) {
        jdbc.update("INSERT INTO payroll_change_notice_recipient (id, notice_id, company_id, company_name, email, "
                        + "vacancy_count, queued_at, created_at, updated_at, created_by, version) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'system', 0)", UUID.randomUUID(), noticeId, companyId,
                companyName, email, vacancyCount, Timestamp.from(queuedAt), Timestamp.from(queuedAt),
                Timestamp.from(queuedAt));
    }

    /**
     * This class's admin (real and active, so the session filter lets the request through) signed in with a token
     * that carries only {@code permissions}, as the login would issue it, read by the application's own converter.
     */
    private RequestPostProcessor admin(String... permissions) {
        Integer securityVersion = jdbc.queryForObject("SELECT security_version FROM admin_user WHERE id = ?",
                Integer.class, adminId);
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(adminId.toString())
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

    /** The rows of {@code content} that are this class's notices, in the list's order. */
    private List<JsonNode> mine(JsonNode content) {
        assertThat(content.isArray()).as("a JSON array: %s", content).isTrue();
        List<JsonNode> rows = new ArrayList<>();
        for (JsonNode row : content) {
            if (noticeIds.contains(UUID.fromString(text(row, "id")))) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static List<UUID> ids(List<JsonNode> rows) {
        return rows.stream().map(row -> UUID.fromString(text(row, "id"))).toList();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isString()).as("%s is a string in %s", field, node).isTrue();
        return value.stringValue();
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
