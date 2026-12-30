package in.anytimework.atwbackend.wallet.api.admin;

import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.wallet.WalletTestFixture;
import in.anytimework.atwbackend.wallet.WalletTestFixture.PayableWorker;
import in.anytimework.atwbackend.wallet.application.WithdrawalView;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_LAST4;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_NUMBER;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_5;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.PAID;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.PROCESSING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The wallet endpoints over real HTTP (wallet v1, build spec D19, D21): the JSON envelope and the
 * {@code $.error.code} the admin screens read.
 *
 * <ul>
 *   <li>A success is {@code success: true} with {@code data} and no {@code error}. A refusal is
 *       {@code success: false} with {@code error} ({@code code}, {@code message}, {@code timestamp}, and
 *       {@code fieldErrors} when one field is to blame) and no {@code data}.</li>
 *   <li>409 {@code WITHDRAWAL_ALREADY_OPEN}, naming the open withdrawal; 422 {@code INSUFFICIENT_BALANCE}, naming
 *       Available; 422 {@code SAME_ADMIN_NOT_ALLOWED} for the admin who asked for it; 409 {@code CONFLICT} for a
 *       stale version, before any other rule; 409 {@code DUPLICATE_UTR} on the field {@code utr}, for a UTR typed
 *       with spaces and small letters. A reason or a UTR is checked once cleaned: a problem is 422 on its field, and a
 *       long one that is fine once cleaned is accepted.</li>
 *   <li>400 {@code VALIDATION_ERROR} for a client sort on the earnings (D21), for an amount with 3 decimals, for a
 *       page too far in and for a finance queue date out of range; 403 {@code ACCESS_DENIED} without the permission,
 *       401 {@code UNAUTHENTICATED} without a token. A refused request saves nothing and changes nothing.</li>
 * </ul>
 *
 * <p><b>How.</b> MockMvc with Spring Security, signed in with a JWT for a real admin row (the session filter checks
 * that the admin is active and the token's security version), as
 * {@code AdminPayrollChangeNoticeControllerIntegrationTest} and {@code AdminVacancyPayChangeControllerIntegrationTest}
 * do; the token comes from {@link WalletTestFixture#authentication}. The responses are read with every decimal as a
 * {@link BigDecimal}, so amounts compare exactly. {@link WalletTestFixture} makes each worker's pay through the real
 * payroll services (one full Daily day in October 2026) and runs the wallet on its test clock with its own rules
 * (minimum ₹1.00, 10 free withdrawals a month, no charge). The tests commit; the fixture deletes every row a test
 * made.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminWalletApiIntegrationTest {

    private static final String BASE = ApiVersions.V1 + "/admin/wallet";
    /** Reads the responses, every JSON number with a fraction as a BigDecimal, so amounts compare exactly. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();
    private static final BigDecimal TEN = new BigDecimal("10.00");
    /** What a stale screen is told (D10). */
    private static final String STALE = "This withdrawal was changed by someone else. Refresh and try again.";

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc;
    private WalletTestFixture fx;
    /**
     * Asks for withdrawals (wallet.view, wallet.withdraw). Holds wallet.payout too, so it is the two-person rule, not a
     * missing permission, that stops this admin taking their own withdrawal further.
     */
    private UUID requester;
    /** Pays them (wallet.view, wallet.payout). */
    private UUID payer;
    /** Only sees them (wallet.view). */
    private UUID viewer;

    @BeforeAll
    void createMasterData() {
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        fx = new WalletTestFixture(webApplicationContext);
        fx.createMasterData();
        requester = fx.staff("wallet.view", "wallet.withdraw", "wallet.payout");
        payer = fx.staff("wallet.view", "wallet.payout");
        viewer = fx.staff("wallet.view");
    }

    @BeforeEach
    void useTheTestDayAndRules() {
        fx.useTestClock();
        fx.useRules("1.00", 10, "0.00");
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            fx.cleanUp();
        } finally {
            SecurityContextHolder.clearContext();
            TestSecurityContextHolder.clearContext();
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ================================================================================================ success

    /**
     * A request answers 200 with {@code success: true}, the withdrawal in {@code data} and no {@code error}: the
     * frozen money, the status and the version the next action sends back, who asked for it, and the bank copy masked
     * (this admin may not see bank details). Fields still empty, like the UTR, are left out.
     */
    @Test
    void aRequest_answersTheSuccessEnvelope_withTheWithdrawal() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();

        JsonNode body = send(json(post(withdrawalsOf(worker)), Map.of("amount", TEN)), admin(requester), 200);

        assertThat(bool(body, "success")).isTrue();
        assertThat(body.has("error")).as("a success has no error: %s", body).isFalse();
        JsonNode withdrawal = body.path("data");
        assertThat(text(withdrawal, "referenceNumber")).matches("WDR\\d{7,}");
        assertThat(text(withdrawal, "workerId")).isEqualTo(worker.toString());
        assertThat(text(withdrawal, "status")).isEqualTo("REQUESTED");
        assertThat(number(withdrawal, "version")).isZero();
        assertThat(decimal(withdrawal, "amount")).isEqualTo(TEN);
        assertThat(decimal(withdrawal, "chargeAmount")).isEqualTo(new BigDecimal("0.00"));
        assertThat(decimal(withdrawal, "bankAmount")).isEqualTo(TEN);
        assertThat(text(withdrawal.path("requestedBy"), "id")).isEqualTo(requester.toString());
        assertThat(text(withdrawal, "bankAccountLast4")).isEqualTo(ACCOUNT_LAST4);
        JsonNode bank = withdrawal.path("bank");
        assertThat(bool(bank, "unmasked")).isFalse();
        assertThat(text(bank, "accountNumber")).endsWith(ACCOUNT_LAST4).isNotEqualTo(ACCOUNT_NUMBER);
        assertThat(withdrawal.has("utr")).as("not paid yet, so left out").isFalse();
        assertThat(withdrawal.has("paidAt")).isFalse();
    }

    // ================================================================================================ 409 / 422

    @Test
    void aSecondRequestWhileOneIsOpen_is409WithdrawalAlreadyOpen_namingIt() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();
        String open = text(data(json(post(withdrawalsOf(worker)), Map.of("amount", TEN)), admin(requester)),
                "referenceNumber");

        JsonNode error = error(json(post(withdrawalsOf(worker)), Map.of("amount", TEN)), admin(requester), 409);

        assertThat(text(error, "code")).isEqualTo("WITHDRAWAL_ALREADY_OPEN");
        assertThat(text(error, "message")).isEqualTo("This worker already has an open withdrawal, " + open
                + ". A new one can be requested once that one is paid or closed.");
        assertThat(error.has("fieldErrors")).isFalse();
        assertThat(fx.withdrawalCount(worker)).isEqualTo(1);
    }

    /** One paisa more than Available, as the wallet summary shows it: 422, naming Available. Nothing is saved. */
    @Test
    void moreThanAvailable_is422InsufficientBalance_namingAvailable() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();
        BigDecimal available = decimal(data(get(walletOf(worker)), admin(viewer)), "available");
        assertThat(available).as("the worker has pay to withdraw").isPositive();
        String shown = WalletSettingKey.Unit.RUPEES.format(available);

        BigDecimal onePaisaMore = available.add(new BigDecimal("0.01"));

        JsonNode error = error(json(post(withdrawalsOf(worker)), Map.of("amount", onePaisaMore)), admin(requester),
                422);

        assertThat(text(error, "code")).isEqualTo("INSUFFICIENT_BALANCE");
        assertThat(text(error, "message"))
                .isEqualTo("Only " + shown + " is available to withdraw. Enter " + shown + " or less.");
        assertThat(fx.withdrawalCount(worker)).isZero();
    }

    /**
     * The admin who asked for a withdrawal can't take it to the bank, though they hold {@code wallet.payout}: 422,
     * and the withdrawal is left as it was. Another admin then can.
     */
    @Test
    void theRequesterTakingTheirOwnWithdrawalToTheBank_is422SameAdminNotAllowed() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();
        UUID id = UUID.fromString(text(data(json(post(withdrawalsOf(worker)), Map.of("amount", TEN)),
                admin(requester)), "id"));

        JsonNode error = error(json(post(action(id, "processing")), Map.of("version", 0)), admin(requester), 422);

        assertThat(text(error, "code")).isEqualTo("SAME_ADMIN_NOT_ALLOWED");
        assertThat(text(error, "message")).isEqualTo("The admin who requested this withdrawal can't also take this "
                + "withdrawal to the bank. Another admin must do it.");
        assertThat(statusAndVersion(id)).isEqualTo("REQUESTED/0");

        JsonNode processing = data(json(post(action(id, "processing")), Map.of("version", 0)), admin(payer));
        assertThat(text(processing, "status")).isEqualTo("PROCESSING");
        assertThat(number(processing, "version")).isEqualTo(1L);
        assertThat(text(processing.path("processingBy"), "id")).isEqualTo(payer.toString());
    }

    /**
     * A screen that still shows version 0 after the withdrawal was taken to the bank (version 1): marking it paid is
     * 409 CONFLICT. So is cancelling it, though it can't be cancelled any more: the stale screen is told first.
     * Nothing changes.
     */
    @Test
    void aStaleVersion_is409Conflict_beforeAnyOtherRule() throws Exception {
        WithdrawalView processing = fx.withdrawal(fx.payableWorker(OCT_5).workerId(), TEN, PROCESSING, requester,
                payer);
        UUID id = processing.id();

        JsonNode paid = error(json(post(action(id, "paid")),
                Map.of("version", 0, "utr", WalletTestFixture.uniqueUtr())), admin(payer), 409);
        assertThat(text(paid, "code")).isEqualTo("CONFLICT");
        assertThat(text(paid, "message")).isEqualTo(STALE);

        JsonNode cancel = error(json(post(action(id, "cancel")), Map.of("version", 0)), admin(requester), 409);
        assertThat(text(cancel, "code")).isEqualTo("CONFLICT");
        assertThat(text(cancel, "message")).isEqualTo(STALE);

        assertThat(statusAndVersion(id)).isEqualTo("PROCESSING/1");
    }

    /**
     * A UTR already recorded on another withdrawal, typed again with spaces and small letters: 409 DUPLICATE_UTR,
     * naming the withdrawal that has it, with the field {@code utr} to fix. The withdrawal stays being processed.
     */
    @Test
    void aUtrAlreadyRecorded_is409DuplicateUtr_onTheUtrField() throws Exception {
        WithdrawalView paidOne = fx.withdrawal(fx.payableWorker(OCT_5).workerId(), TEN, PAID, requester, payer);
        WithdrawalView processing = fx.withdrawal(fx.payableWorker(OCT_5).workerId(), TEN, PROCESSING, requester,
                payer);
        String utr = paidOne.utr();
        String typed = " " + utr.substring(0, 3).toLowerCase(Locale.ROOT) + " " + utr.substring(3) + " ";

        JsonNode error = error(json(post(action(processing.id(), "paid")),
                Map.of("version", processing.version(), "utr", typed)), admin(payer), 409);

        String message = "This UTR is already recorded on withdrawal " + paidOne.referenceNumber() + ".";
        assertThat(text(error, "code")).isEqualTo("DUPLICATE_UTR");
        assertThat(text(error, "message")).isEqualTo(message);
        JsonNode fieldErrors = error.path("fieldErrors");
        assertThat(fieldErrors.size()).as("one field to fix in %s", error).isEqualTo(1);
        assertThat(text(fieldErrors.path(0), "field")).isEqualTo("utr");
        assertThat(text(fieldErrors.path(0), "message")).isEqualTo(message);
        assertThat(statusAndVersion(processing.id())).isEqualTo("PROCESSING/" + processing.version());
    }

    /**
     * The reason and the UTR are checked once cleaned, over HTTP as in the service (D13, D14). A reason of 501
     * characters is 422 on the field {@code reason}, and a UTR of 101 letters 422 on the field {@code utr}: never a 400
     * from the request's own validation. A UTR padded with spaces past 100 characters, and a reason of 500 characters
     * padded with spaces, are accepted and stored cleaned.
     */
    @Test
    void aReasonOrAUtr_isCheckedOnceCleaned_andAProblemIs422OnItsField() throws Exception {
        WithdrawalView processing = fx.withdrawal(fx.payableWorker(OCT_5).workerId(), TEN, PROCESSING, requester,
                payer);
        UUID id = processing.id();

        JsonNode tooLong = error(json(post(action(id, "failed")),
                Map.of("version", processing.version(), "reason", "x".repeat(501))), admin(payer), 422);
        assertThat(text(tooLong, "code")).isEqualTo("BUSINESS_RULE_VIOLATION");
        assertThat(text(tooLong, "message")).isEqualTo("A reason can have at most 500 characters.");
        assertThat(fields(tooLong)).containsExactly("reason");

        JsonNode longUtr = error(json(post(action(id, "paid")),
                Map.of("version", processing.version(), "utr", "A".repeat(101))), admin(payer), 422);
        assertThat(text(longUtr, "code")).isEqualTo("BUSINESS_RULE_VIOLATION");
        assertThat(text(longUtr, "message")).isEqualTo("Enter the bank's reference (UTR): 6 to 30 letters or digits.");
        assertThat(fields(longUtr)).containsExactly("utr");
        assertThat(statusAndVersion(id)).as("nothing changed").isEqualTo("PROCESSING/" + processing.version());

        String utr = WalletTestFixture.uniqueUtr();
        JsonNode paid = data(json(post(action(id, "paid")),
                Map.of("version", processing.version(), "utr", " ".repeat(50) + utr + " ".repeat(50))), admin(payer));
        assertThat(text(paid, "status")).isEqualTo("PAID");
        assertThat(text(paid, "utr")).isEqualTo(utr);

        String longest = "y".repeat(500);
        JsonNode returned = data(json(post(action(id, "returned")),
                Map.of("version", number(paid, "version"), "reason", "  " + longest + "  ")), admin(payer));
        assertThat(text(returned, "status")).isEqualTo("RETURNED");
        assertThat(text(returned, "closeReason")).as("500 characters once trimmed").isEqualTo(longest);
    }

    // ================================================================================================ 400 / 403 / 401

    /** The earnings are always newest first (D21): a client sort is 400. The same request with no sort is a page. */
    @Test
    void aClientSortOnTheEarnings_is400_andWithNoSortTheyArePaged() throws Exception {
        PayableWorker worker = fx.payableWorker(OCT_5);

        JsonNode error = error(get(earningsOf(worker.workerId())).param("sort", "creditDate,desc"), admin(viewer),
                400);
        assertThat(text(error, "code")).isEqualTo("VALIDATION_ERROR");
        assertThat(text(error, "message"))
                .isEqualTo("Earnings are always shown newest first, so they can't be sorted.");

        JsonNode page = data(get(earningsOf(worker.workerId())), admin(viewer));
        List<String> creditIds = new ArrayList<>();
        for (JsonNode line : page.path("content")) {
            creditIds.add(text(line, "creditId"));
        }
        assertThat(creditIds).containsExactly(worker.credits().get(0).id().toString());
        assertThat(number(page, "size")).as("the default page size").isEqualTo(100L);
    }

    /**
     * A page that starts past what a query can skip (page × size above 2,147,483,647 rows) is 400 on each of the three
     * lists, and so is a finance queue date outside 2000-01-01 to 9999-12-31: the caller's mistakes, never a 500 or a
     * misleading 409. Both ends of the date range are accepted.
     */
    @Test
    void aPageTooFarIn_orAQueueDateOutOfRange_is400() throws Exception {
        UUID worker = fx.worker();
        String queue = BASE + "/withdrawals";

        for (String list : List.of(queue, withdrawalsOf(worker), earningsOf(worker))) {
            JsonNode error = error(get(list).param("page", "30000000"), admin(viewer), 400);
            assertThat(text(error, "code")).as(list).isEqualTo("VALIDATION_ERROR");
            assertThat(text(error, "message")).as(list).isEqualTo("The page number is too large for this page size.");
        }

        for (Map.Entry<String, String> date : List.of(Map.entry("requestedTo", "+999999999-12-31"),
                Map.entry("requestedFrom", "+300000-01-01"), Map.entry("requestedFrom", "1999-12-31"))) {
            JsonNode error = error(get(queue).param(date.getKey(), date.getValue()), admin(viewer), 400);
            assertThat(text(error, "code")).as(date.toString()).isEqualTo("VALIDATION_ERROR");
            assertThat(text(error, "message")).as(date.toString())
                    .isEqualTo(date.getKey() + " must be between 2000-01-01 and 9999-12-31.");
        }

        JsonNode page = data(get(queue).param("workerId", worker.toString()).param("requestedFrom", "2000-01-01")
                .param("requestedTo", "9999-12-31"), admin(viewer));
        assertThat(number(page, "totalElements")).as("both ends of the range are accepted").isZero();
    }

    /**
     * Slice 3, the workers below zero: a sort other than {@code firstSeenAt} or {@code updatedAt} is 400; a page lists
     * each worker with their current figures, and a row left for a worker at zero or more is dropped by the read.
     */
    @Test
    void theBelowZeroList_refusesAnUnknownSort_andDropsAWorkerAtZeroOrMore() throws Exception {
        String list = BASE + "/negative-balances";
        JsonNode error = error(get(list).param("sort", "available,desc"), admin(viewer), 400);
        assertThat(text(error, "code")).isEqualTo("VALIDATION_ERROR");

        PayableWorker worker = fx.payableWorker(OCT_5);
        jdbc.update("INSERT INTO wallet_negative_balance (worker_id, first_seen_at, last_balance, last_source, "
                + "updated_at) VALUES (?, now(), -5.00, 'MONTH_RELEASE', now())", worker.workerId());

        JsonNode page = data(get(list).param("sort", "updatedAt,desc"), admin(viewer));
        for (JsonNode row : page.path("content")) {
            assertThat(text(row, "workerId")).as("a worker with pay is not below zero")
                    .isNotEqualTo(worker.workerId().toString());
            assertThat(row.path("available").decimalValue()).isNegative();
        }
        Integer left = jdbc.queryForObject("SELECT COUNT(*) FROM wallet_negative_balance WHERE worker_id = ?",
                Integer.class, worker.workerId());
        assertThat(left).as("the stale row is gone").isZero();
    }

    /** An amount with 3 decimals is refused by the request's own validation, on the field {@code amount}. */
    @Test
    void anAmountWithThreeDecimals_is400_onTheAmountField() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();

        for (String endpoint : List.of(withdrawalsOf(worker), withdrawalsOf(worker) + "/quote")) {
            JsonNode error = error(json(post(endpoint), Map.of("amount", new BigDecimal("10.005"))),
                    admin(requester), 400);
            assertThat(text(error, "code")).as(endpoint).isEqualTo("VALIDATION_ERROR");
            assertThat(text(error, "message")).as(endpoint).isEqualTo("Request validation failed");
            assertThat(fields(error)).as(endpoint).containsExactly("amount");
        }
        assertThat(fx.withdrawalCount(worker)).isZero();
    }

    /**
     * An admin who may only view is refused a request (403), though the same token reads the wallet, so the 403 is
     * the permission and not a broken session. Without a token the answer is 401. Nothing is saved.
     */
    @Test
    void withoutThePermission_is403_andWithoutAToken_is401() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();

        JsonNode forbidden = error(json(post(withdrawalsOf(worker)), Map.of("amount", TEN)), admin(viewer), 403);
        assertThat(text(forbidden, "code")).isEqualTo("ACCESS_DENIED");
        JsonNode unauthenticated = error(json(post(withdrawalsOf(worker)), Map.of("amount", TEN)), null, 401);
        assertThat(text(unauthenticated, "code")).isEqualTo("UNAUTHENTICATED");

        assertThat(data(get(walletOf(worker)), admin(viewer)).has("available")).as("the viewer reads the wallet")
                .isTrue();
        assertThat(fx.withdrawalCount(worker)).isZero();
    }

    // ================================================================================================ helpers

    /** A request signed in as the admin, with the admin's current security version (the session filter checks it). */
    private RequestPostProcessor admin(UUID adminId) {
        return SecurityMockMvcRequestPostProcessors.authentication(fx.authentication(adminId));
    }

    /** Sends {@code request} as {@code who}, expects 200 with the success envelope, and returns its {@code data}. */
    private JsonNode data(MockHttpServletRequestBuilder request, RequestPostProcessor who) throws Exception {
        JsonNode body = send(request, who, 200);
        assertThat(bool(body, "success")).isTrue();
        assertThat(body.has("error")).as("a success has no error: %s", body).isFalse();
        return body.path("data");
    }

    /**
     * Sends {@code request} as {@code who}, expects {@code httpStatus} with the error envelope (no {@code data}, a
     * {@code timestamp}), and returns its {@code error}.
     */
    private JsonNode error(MockHttpServletRequestBuilder request, RequestPostProcessor who, int httpStatus)
            throws Exception {
        JsonNode body = send(request, who, httpStatus);
        assertThat(bool(body, "success")).isFalse();
        assertThat(body.has("data")).as("an error has no data: %s", body).isFalse();
        JsonNode error = body.path("error");
        assertThat(error.has("timestamp")).as("the error says when: %s", body).isTrue();
        return error;
    }

    /** Sends {@code request} as {@code who} ({@code null}: no token), expects {@code httpStatus}, returns the body. */
    private JsonNode send(MockHttpServletRequestBuilder request, RequestPostProcessor who, int httpStatus)
            throws Exception {
        MvcResult result = mvc.perform(who == null ? request : request.with(who)).andReturn();
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as("the status of %s", content).isEqualTo(httpStatus);
        return JSON.readTree(content);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Map<String, ?> body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
    }

    private static String walletOf(UUID workerId) {
        return BASE + "/workers/" + workerId;
    }

    private static String earningsOf(UUID workerId) {
        return walletOf(workerId) + "/earnings";
    }

    private static String withdrawalsOf(UUID workerId) {
        return walletOf(workerId) + "/withdrawals";
    }

    /** A withdrawal's action endpoint, e.g. {@code /withdrawals/{id}/paid}. */
    private static String action(UUID withdrawalId, String action) {
        return BASE + "/withdrawals/" + withdrawalId + "/" + action;
    }

    /** The withdrawal's status and version as stored, e.g. {@code PAID/2}. */
    private String statusAndVersion(UUID withdrawalId) {
        return jdbc.queryForObject("SELECT status || '/' || version FROM wallet_withdrawal WHERE id = ?",
                String.class, withdrawalId);
    }

    /** The fields an error names, in order. */
    private static List<String> fields(JsonNode error) {
        List<String> fields = new ArrayList<>();
        for (JsonNode problem : error.path("fieldErrors")) {
            fields.add(text(problem, "field"));
        }
        return fields;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isString()).as("%s is a string in %s", field, node).isTrue();
        return value.stringValue();
    }

    private static BigDecimal decimal(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isNumber()).as("%s is a number in %s", field, node).isTrue();
        return value.decimalValue();
    }

    private static long number(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isIntegralNumber()).as("%s is a whole number in %s", field, node).isTrue();
        return value.longValue();
    }

    private static boolean bool(JsonNode node, String field) {
        JsonNode value = node.path(field);
        assertThat(value.isBoolean()).as("%s is true or false in %s", field, node).isTrue();
        return value.booleanValue();
    }
}
