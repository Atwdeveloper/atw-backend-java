package in.anytimework.atwbackend.wallet;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.wallet.api.admin.AdminWalletController;
import in.anytimework.atwbackend.wallet.api.admin.AdminWalletSettingController;
import in.anytimework.atwbackend.wallet.api.admin.AdminWithdrawalController;
import in.anytimework.atwbackend.wallet.api.admin.dto.MarkWithdrawalPaidRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.ScheduleWalletSettingChangeRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalAmountRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalReasonRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalVersionRequest;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Who may call the 18 wallet endpoints (wallet v1, build spec section 5, D16, C7, and slice 3's below-zero list): a
 * read needs {@code wallet.view},
 * asking for or cancelling a withdrawal {@code wallet.withdraw}, every payment step {@code wallet.payout}, and a
 * settings change a Super Admin.
 *
 * <ul>
 *   <li>An admin holding every other wallet permission (and {@code workers.view_bank_details}) is refused on each
 *       endpoint that needs the one they lack. A staff admin holding every wallet permission is refused a settings
 *       change.</li>
 *   <li>An admin holding only the endpoint's permission gets through, and a Super Admin gets through on every
 *       endpoint. Getting through is proven by what the endpoint answers next: a page or a list, the 404 of an id
 *       that doesn't exist, or the settings rule "Pick a future date." (never a 403).</li>
 *   <li>Over HTTP, every endpoint without a token answers 401 {@code UNAUTHENTICATED}.</li>
 * </ul>
 *
 * <p><b>How.</b> The same shape as {@code VacancyPayTermsAuthorizationIntegrationTest}: one table of endpoints, and
 * the real, Spring-proxied controllers called under a simulated sign-in ({@link WalletTestFixture#actingAs}) of real
 * admins made by {@link WalletTestFixture#staff} and {@link WalletTestFixture#superAdmin}. Every id is one that doesn't
 * exist and the settings change is dated in the past, so nothing is ever saved; the class deletes its admins and roles
 * at the end. {@code WalletSettingAuthorizationIntegrationTest} checks the settings endpoints on their own; they are in
 * this table too, so all 18 endpoints are in one place.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminWalletAuthorizationIntegrationTest {

    private static final String BASE = ApiVersions.V1 + "/admin/wallet";

    private static final String VIEW = "wallet.view";
    private static final String WITHDRAW = "wallet.withdraw";
    private static final String PAYOUT = "wallet.payout";
    private static final String VIEW_BANK_DETAILS = "workers.view_bank_details";
    private static final List<String> WALLET_PERMISSIONS = List.of(VIEW, WITHDRAW, PAYOUT);

    /** What an endpoint answers an admin who gets through, for an id that doesn't exist. */
    private static final String NOT_FOUND = "RESOURCE_NOT_FOUND";
    /** What a settings change dated in the past is answered. */
    private static final String BUSINESS_RULE_VIOLATION = "BUSINESS_RULE_VIOLATION";

    /** Ids that are never a worker, a withdrawal or a settings change. */
    private static final UUID UNKNOWN_WORKER = UUID.randomUUID();
    private static final UUID UNKNOWN_WITHDRAWAL = UUID.randomUUID();
    private static final UUID UNKNOWN_SETTING = UUID.randomUUID();

    /** The earnings take no sort (D21). */
    private static final Pageable UNSORTED = PageRequest.of(0, 20);
    private static final Pageable NEWEST_FIRST = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "requestedAt"));
    private static final Pageable OLDEST_FIRST = PageRequest.of(0, 20, Sort.by("requestedAt"));
    private static final Pageable LONGEST_BELOW = PageRequest.of(0, 20, Sort.by("firstSeenAt"));
    private static final String REASON = "Authorization test";

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private AdminWalletController walletController;
    @Autowired
    private AdminWithdrawalController withdrawalController;
    @Autowired
    private AdminWalletSettingController settingController;
    @Autowired
    private Clock clock;

    private MockMvc mvc;
    private WalletTestFixture fx;
    /** For each wallet permission: a staff admin holding only it. */
    private final Map<String, UUID> onlyThePermission = new HashMap<>();
    /** For each wallet permission: a staff admin holding every other one, and {@code workers.view_bank_details}. */
    private final Map<String, UUID> everyOtherPermission = new HashMap<>();
    /** A staff admin holding every wallet permission and {@code workers.view_bank_details}. */
    private UUID everyWalletPermission;
    private UUID superAdmin;

    /**
     * One endpoint: the permission it needs ({@code null}: Super Admin only), the call, the error code it answers an
     * admin who gets through ({@code null}: a normal answer), and its HTTP method and path.
     */
    private record Endpoint(String name, String permission, Supplier<ApiResponse<?>> call, String answer,
                            HttpMethod method, String path) {
        @Override
        public String toString() {
            return name;
        }
    }

    /** Who calls the endpoint. */
    private enum Who { ONLY_ITS_PERMISSION, EVERY_OTHER_PERMISSION, EVERY_WALLET_PERMISSION, SUPER_ADMIN }

    @BeforeAll
    void createAdmins() {
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        fx = new WalletTestFixture(webApplicationContext);
        for (String permission : WALLET_PERMISSIONS) {
            onlyThePermission.put(permission, fx.staff(permission));
            List<String> others = new ArrayList<>(WALLET_PERMISSIONS);
            others.remove(permission);
            others.add(VIEW_BANK_DETAILS);
            everyOtherPermission.put(permission, fx.staff(others.toArray(String[]::new)));
        }
        everyWalletPermission = fx.staff(VIEW, WITHDRAW, PAYOUT, VIEW_BANK_DETAILS);
        superAdmin = fx.superAdmin();
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @AfterAll
    void deleteAdmins() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ====================================================================================== the table

    /** The 18 endpoints, in the order of build spec section 5, then slice 3's list. */
    private List<Endpoint> endpoints() {
        WithdrawalAmountRequest amount = new WithdrawalAmountRequest(new BigDecimal("10.00"));
        WithdrawalReasonRequest reason = new WithdrawalReasonRequest(0L, REASON);
        String worker = BASE + "/workers/" + UNKNOWN_WORKER;
        String withdrawal = BASE + "/withdrawals/" + UNKNOWN_WITHDRAWAL;
        return List.of(
                new Endpoint("wallet summary", VIEW, () -> walletController.summary(UNKNOWN_WORKER), NOT_FOUND,
                        HttpMethod.GET, worker),
                new Endpoint("earnings", VIEW,
                        () -> walletController.earnings(UNKNOWN_WORKER, null, null, UNSORTED), NOT_FOUND,
                        HttpMethod.GET, worker + "/earnings"),
                new Endpoint("a worker's withdrawals", VIEW,
                        () -> walletController.withdrawals(UNKNOWN_WORKER, null, NEWEST_FIRST), NOT_FOUND,
                        HttpMethod.GET, worker + "/withdrawals"),
                new Endpoint("quote", WITHDRAW, () -> withdrawalController.quote(UNKNOWN_WORKER, amount), NOT_FOUND,
                        HttpMethod.POST, worker + "/withdrawals/quote"),
                new Endpoint("request", WITHDRAW, () -> withdrawalController.request(UNKNOWN_WORKER, amount),
                        NOT_FOUND, HttpMethod.POST, worker + "/withdrawals"),
                new Endpoint("finance queue", VIEW,
                        () -> withdrawalController.list(null, UNKNOWN_WORKER, null, null, OLDEST_FIRST), null,
                        HttpMethod.GET, BASE + "/withdrawals"),
                new Endpoint("one withdrawal", VIEW, () -> withdrawalController.get(UNKNOWN_WITHDRAWAL), NOT_FOUND,
                        HttpMethod.GET, withdrawal),
                new Endpoint("take to the bank", PAYOUT, () -> withdrawalController.startProcessing(
                        UNKNOWN_WITHDRAWAL, new WithdrawalVersionRequest(0L)), NOT_FOUND,
                        HttpMethod.POST, withdrawal + "/processing"),
                new Endpoint("mark paid", PAYOUT, () -> withdrawalController.markPaid(UNKNOWN_WITHDRAWAL,
                        new MarkWithdrawalPaidRequest(0L, WalletTestFixture.uniqueUtr())), NOT_FOUND,
                        HttpMethod.POST, withdrawal + "/paid"),
                new Endpoint("mark failed", PAYOUT, () -> withdrawalController.markFailed(UNKNOWN_WITHDRAWAL, reason),
                        NOT_FOUND, HttpMethod.POST, withdrawal + "/failed"),
                new Endpoint("mark returned", PAYOUT,
                        () -> withdrawalController.markReturned(UNKNOWN_WITHDRAWAL, reason), NOT_FOUND,
                        HttpMethod.POST, withdrawal + "/returned"),
                new Endpoint("reject", PAYOUT, () -> withdrawalController.reject(UNKNOWN_WITHDRAWAL, reason),
                        NOT_FOUND, HttpMethod.POST, withdrawal + "/reject"),
                new Endpoint("cancel", WITHDRAW, () -> withdrawalController.cancel(UNKNOWN_WITHDRAWAL, reason),
                        NOT_FOUND, HttpMethod.POST, withdrawal + "/cancel"),
                new Endpoint("settings", VIEW, () -> settingController.list(null), null,
                        HttpMethod.GET, BASE + "/settings"),
                new Endpoint("a setting's history", VIEW,
                        () -> settingController.history(WalletSettingKey.MIN_WITHDRAWAL_AMOUNT), null, HttpMethod.GET,
                        BASE + "/settings/" + WalletSettingKey.MIN_WITHDRAWAL_AMOUNT.name() + "/history"),
                new Endpoint("schedule a settings change", null, () -> settingController.schedule(pastChange()),
                        BUSINESS_RULE_VIOLATION, HttpMethod.POST, BASE + "/settings"),
                new Endpoint("cancel a settings change", null, () -> settingController.cancel(UNKNOWN_SETTING),
                        NOT_FOUND, HttpMethod.DELETE, BASE + "/settings/" + UNKNOWN_SETTING),
                new Endpoint("workers below zero", VIEW, () -> walletController.negativeBalances(LONGEST_BELOW),
                        null, HttpMethod.GET, BASE + "/negative-balances"));
    }

    /**
     * Each endpoint with each caller: the admin holding only its permission and the Super Admin get through; the admin
     * holding every other permission is refused. A Super-Admin-only endpoint refuses the admin holding every wallet
     * permission.
     */
    Stream<Arguments> table() {
        List<Arguments> rows = new ArrayList<>();
        for (Endpoint endpoint : endpoints()) {
            if (endpoint.permission() == null) {
                rows.add(Arguments.of(endpoint, Who.EVERY_WALLET_PERMISSION, false));
            } else {
                rows.add(Arguments.of(endpoint, Who.ONLY_ITS_PERMISSION, true));
                rows.add(Arguments.of(endpoint, Who.EVERY_OTHER_PERMISSION, false));
            }
            rows.add(Arguments.of(endpoint, Who.SUPER_ADMIN, true));
        }
        return rows.stream();
    }

    Stream<Endpoint> allEndpoints() {
        return endpoints().stream();
    }

    // ====================================================================================== the tests

    @ParameterizedTest(name = "{0} as {1}: allowed = {2}")
    @MethodSource("table")
    void eachEndpoint_eachCaller(Endpoint endpoint, Who who, boolean allowed) {
        UUID adminId = admin(endpoint, who);

        Throwable thrown = catchThrowable(() -> assertThat(fx.actingAs(adminId, endpoint.call()).success()).isTrue());

        if (!allowed) {
            assertThat(thrown).as("%s as %s", endpoint, who).isInstanceOf(AccessDeniedException.class);
        } else if (endpoint.answer() == null) {
            assertThat(thrown).as("%s as %s", endpoint, who).isNull();
        } else {
            assertThat(thrown).as("%s as %s", endpoint, who).isInstanceOfSatisfying(ApplicationException.class,
                    e -> assertThat(e.getCode()).as("%s as %s", endpoint, who).isEqualTo(endpoint.answer()));
        }
    }

    @ParameterizedTest(name = "{0} over HTTP with no token: 401")
    @MethodSource("allEndpoints")
    void eachEndpoint_overHttpWithNoToken_is401(Endpoint endpoint) throws Exception {
        mvc.perform(request(endpoint.method(), endpoint.path())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
    }

    // ====================================================================================== helpers

    private UUID admin(Endpoint endpoint, Who who) {
        return switch (who) {
            case ONLY_ITS_PERMISSION -> onlyThePermission.get(endpoint.permission());
            case EVERY_OTHER_PERMISSION -> everyOtherPermission.get(endpoint.permission());
            case EVERY_WALLET_PERMISSION -> everyWalletPermission;
            case SUPER_ADMIN -> superAdmin;
        };
    }

    /** A change dated two days ago: refused by the settings rules ("Pick a future date."), so nothing is saved. */
    private ScheduleWalletSettingChangeRequest pastChange() {
        return new ScheduleWalletSettingChangeRequest(WalletSettingKey.MIN_WITHDRAWAL_AMOUNT, new BigDecimal("5.00"),
                LocalDate.now(clock).minusDays(2), REASON);
    }
}
