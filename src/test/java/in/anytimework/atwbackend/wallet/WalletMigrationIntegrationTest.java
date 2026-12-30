package in.anytimework.atwbackend.wallet;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.shared.security.WorkerEncryptedStringConverter;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The schema V99 ({@code V99__wallet.sql}, wallet v1, build spec section 2) leaves on the real database, read from the
 * catalog and proven with rows:
 *
 * <ul>
 *   <li>{@code wallet_withdrawal}: its columns; every CHECK by name (amounts, codes, the bank copy, the UTR's format,
 *       each step's time and admin matching the status, the close reason, and the two-person rule backstops); the
 *       unique reference and UTR; one open withdrawal per worker; the delete rules of its foreign keys; and the
 *       account number column holding the ciphertext the worker PII converter writes.</li>
 *   <li>{@code wallet_withdrawal_reference_seq}: starts at 1 and counts up by 1.</li>
 *   <li>{@code wallet_setting}: its columns, the hard floors of each key (the upper limits live in
 *       {@link WalletSettingKey}), one live value per key and date, and the three starting values.</li>
 *   <li>The three wallet permissions, granted to no role a migration made.</li>
 *   <li>V100 ({@code V100__wallet_negative_balance.sql}, slice 3): {@code wallet_negative_balance}, its columns, that it
 *       holds only balances below zero with a source, and that its row goes with its worker.</li>
 * </ul>
 *
 * <p>Each refused row breaks only the CHECK it is about (PostgreSQL checks a row's CHECKs in the order of their names
 * and reports the first that fails), except where a comment says so. Every wallet row is written with plain SQL inside
 * a transaction that is always rolled back, so this class needs no wallet entity and leaves no wallet row behind. The
 * two workers ({@link CreditTestFixture}) and two admins the rows point at are committed once and deleted after the
 * class.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WalletMigrationIntegrationTest {

    /** PostgreSQL's SQL states for a broken CHECK and a duplicate unique key. */
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";

    private static final String WITHDRAWAL = "wallet_withdrawal";
    private static final String SETTING = "wallet_setting";
    private static final String NEGATIVE = "wallet_negative_balance";
    private static final String OPEN_PER_WORKER = "uq_wallet_withdrawal_open_per_worker";
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-30T11:00:00+05:30");
    /** Far from any date a real or test change uses, so a test setting row never meets one. */
    private static final LocalDate FAR_FUTURE = LocalDate.of(2099, 1, 1);
    private static final String ACCOUNT_NUMBER = "123456789012345678";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private WorkerEncryptedStringConverter accountNumberConverter;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private CreditTestFixture fx;
    private final List<UUID> adminIds = new ArrayList<>();
    private UUID worker;
    private UUID otherWorker;
    /** Asks for every test withdrawal. */
    private UUID requester;
    /** Takes them to the bank, pays, fails, returns and rejects them. */
    private UUID payer;

    @BeforeAll
    void createWorkersAndAdmins() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        worker = fx.newWorker();
        otherWorker = fx.newWorker();
        requester = newAdmin("Wallet IT Requester");
        payer = newAdmin("Wallet IT Payer");
    }

    /** No wallet row was ever committed, so the workers and admins have nothing pointing at them. */
    @AfterAll
    void deleteWorkersAndAdmins() {
        try {
            if (fx != null) {
                fx.cleanUp();
                fx.deleteMasterData();
            }
        } finally {
            for (UUID adminId : adminIds) {
                jdbc.update("DELETE FROM admin_user WHERE id = ?", adminId);
            }
        }
    }

    // ================================================================================== wallet_withdrawal: catalog

    @Test
    void withdrawal_hasTheColumnsOfTheSpec() {
        assertColumn(WITHDRAWAL, "id", "uuid", null, false);
        assertColumn(WITHDRAWAL, "reference_number", "character varying", 20, false);
        assertColumn(WITHDRAWAL, "worker_id", "uuid", null, false);
        assertNumericColumn(WITHDRAWAL, "amount", 14, 2, false);
        assertNumericColumn(WITHDRAWAL, "charge_amount", 14, 2, false);
        assertNumericColumn(WITHDRAWAL, "bank_amount", 14, 2, false);
        assertColumn(WITHDRAWAL, "month_sequence", "integer", null, false);
        assertColumn(WITHDRAWAL, "free_count_at_request", "integer", null, false);
        assertColumn(WITHDRAWAL, "status", "character varying", 20, false);
        assertColumn(WITHDRAWAL, "requested_via", "character varying", 20, false);
        assertColumn(WITHDRAWAL, "payout_method", "character varying", 20, false);
        assertColumn(WITHDRAWAL, "bank_account_number", "character varying", 255, false);
        assertColumn(WITHDRAWAL, "bank_account_last4", "character varying", 4, false);
        assertColumn(WITHDRAWAL, "bank_ifsc", "character varying", 15, false);
        assertColumn(WITHDRAWAL, "bank_holder_name", "character varying", 150, false);
        assertColumn(WITHDRAWAL, "bank_name", "character varying", 150, true);
        for (String admin : List.of("requested_by_admin_id", "processing_by_admin_id", "paid_by_admin_id",
                "closed_by_admin_id")) {
            assertColumn(WITHDRAWAL, admin, "uuid", null, true);
        }
        assertColumn(WITHDRAWAL, "requested_at", "timestamp with time zone", null, false);
        for (String at : List.of("processing_at", "paid_at", "closed_at")) {
            assertColumn(WITHDRAWAL, at, "timestamp with time zone", null, true);
        }
        assertColumn(WITHDRAWAL, "utr", "character varying", 30, true);
        assertColumn(WITHDRAWAL, "close_reason", "character varying", 500, true);
        assertColumn(WITHDRAWAL, "created_at", "timestamp with time zone", null, false);
        assertColumn(WITHDRAWAL, "updated_at", "timestamp with time zone", null, false);
        assertColumn(WITHDRAWAL, "created_by", "character varying", 100, true);
        assertColumn(WITHDRAWAL, "updated_by", "character varying", 100, true);
        assertColumn(WITHDRAWAL, "version", "bigint", null, false);
    }

    @Test
    void withdrawal_hasItsUniqueKeysAndIndexes() {
        assertThat(constraintDefinition(WITHDRAWAL, "uq_wallet_withdrawal_reference")).singleElement().asString()
                .isEqualTo("UNIQUE (reference_number)");
        assertThat(constraintDefinition(WITHDRAWAL, "uq_wallet_withdrawal_utr")).singleElement().asString()
                .isEqualTo("UNIQUE (utr)");
        assertThat(indexDefinition(WITHDRAWAL, OPEN_PER_WORKER)).singleElement().asString()
                .startsWith("CREATE UNIQUE INDEX").contains("(worker_id)").contains("WHERE")
                .contains("'REQUESTED'").contains("'PROCESSING'").doesNotContain("'PAID'");
        assertThat(indexDefinition(WITHDRAWAL, "idx_wallet_withdrawal_worker_requested")).singleElement().asString()
                .contains("(worker_id, requested_at)");
        assertThat(indexDefinition(WITHDRAWAL, "idx_wallet_withdrawal_status_requested")).singleElement().asString()
                .contains("(status, requested_at)");
    }

    /**
     * A worker with money history is never deleted, nor the admin who asked for a withdrawal (both are soft-deleted
     * in practice); the admins of the later steps may go, and the row keeps its times.
     */
    @Test
    void withdrawal_foreignKeys_restrictTheWorkerAndTheRequester_andLetTheOtherAdminsGo() {
        Map<String, String> rules = new LinkedHashMap<>();
        for (Map<String, Object> key : jdbc.queryForList("SELECT a.attname::text AS column_name, "
                + "c.confrelid::regclass::text AS referenced, c.confdeltype::text AS on_delete FROM pg_constraint c "
                + "JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1] "
                + "WHERE c.conrelid = ?::text::regclass AND c.contype = 'f'", WITHDRAWAL)) {
            rules.put((String) key.get("column_name"), key.get("referenced") + " " + key.get("on_delete"));
        }

        // 'r' = ON DELETE RESTRICT, 'n' = ON DELETE SET NULL.
        assertThat(rules).containsOnly(
                entry("worker_id", "worker r"),
                entry("requested_by_admin_id", "admin_user r"),
                entry("processing_by_admin_id", "admin_user n"),
                entry("paid_by_admin_id", "admin_user n"),
                entry("closed_by_admin_id", "admin_user n"));
    }

    @Test
    void theReferenceSequence_startsAt1_andCountsUpBy1() {
        Map<String, Object> sequence = jdbc.queryForMap("SELECT start_value, increment_by FROM pg_sequences "
                + "WHERE schemaname = current_schema() AND sequencename = 'wallet_withdrawal_reference_seq'");
        assertThat(sequence).containsEntry("start_value", 1L).containsEntry("increment_by", 1L);

        // nextval is never rolled back: this spends two reference numbers, which is harmless (gaps are allowed).
        Long first = jdbc.queryForObject("SELECT nextval('wallet_withdrawal_reference_seq')", Long.class);
        Long second = jdbc.queryForObject("SELECT nextval('wallet_withdrawal_reference_seq')", Long.class);
        assertThat(second).isGreaterThan(first);
    }

    // ================================================================================== wallet_withdrawal: rows

    @Test
    void withdrawal_acceptsAValidRowInEveryStatus() {
        assertAllowed("requested", requested(worker));
        assertAllowed("processing", processing(worker));
        assertAllowed("paid", paid(worker));
        assertAllowed("failed", failed(worker));
        assertAllowed("returned", returned(worker));
        assertAllowed("rejected", rejected(worker));
        assertAllowed("cancelled by its own requester, with no reason", cancelled(worker));
        assertAllowed("a charge taken out of the amount", amounts(requested(worker), "100.00", "10.00", "90.00"));
        assertAllowed("no bank name, a short account number", with(with(requested(worker), "bank_name", null),
                "bank_account_last4", "12"));
    }

    @Test
    void withdrawal_checksTheAmounts() {
        assertRefusedBy("chk_wallet_withdrawal_charge", amounts(requested(worker), "100.00", "-1.00", "101.00"));
        assertRefusedBy("chk_wallet_withdrawal_bank_amount", amounts(requested(worker), "100.00", "10.00", "100.00"));
        assertRefusedBy("chk_wallet_withdrawal_bank_amount", amounts(requested(worker), "10.00", "10.00", "0.00"));
        // An amount of 0 can't leave the bank amount above 0, so both rules break: the amount rule is named first.
        assertRefusedBy("chk_wallet_withdrawal_amount", amounts(requested(worker), "0.00", "0.00", "0.00"));
        assertRefusedBy("chk_wallet_withdrawal_month_sequence", with(requested(worker), "month_sequence", 0));
        assertRefusedBy("chk_wallet_withdrawal_free_count", with(requested(worker), "free_count_at_request", -1));
    }

    @Test
    void withdrawal_checksTheCodesAndTheRequester() {
        assertRefusedBy("chk_wallet_withdrawal_status", with(requested(worker), "status", "PENDING"));
        assertRefusedBy("chk_wallet_withdrawal_requested_via", with(requested(worker), "requested_via", "WORKER"));
        assertRefusedBy("chk_wallet_withdrawal_payout_method", with(requested(worker), "payout_method", "PAYOUT_API"));
        assertRefusedBy("chk_wallet_withdrawal_admin_requester", with(requested(worker), "requested_by_admin_id", null));
    }

    @Test
    void withdrawal_checksTheBankCopy() {
        assertRefusedBy("chk_wallet_withdrawal_last4", with(requested(worker), "bank_account_last4", ""));
        assertRefusedBy("chk_wallet_withdrawal_ifsc", with(requested(worker), "bank_ifsc", "   "));
        assertRefusedBy("chk_wallet_withdrawal_holder", with(requested(worker), "bank_holder_name", " "));
    }

    @Test
    void withdrawal_takesAUtrOf6To30CapitalsAndDigitsOnly() {
        assertRefusedBy("chk_wallet_withdrawal_utr_format", with(paid(worker), "utr", "utr" + random(9)));
        assertRefusedBy("chk_wallet_withdrawal_utr_format", with(paid(worker), "utr", "UTR " + random(9)));
        assertRefusedBy("chk_wallet_withdrawal_utr_format", with(paid(worker), "utr", random(5)));
        assertAllowed("6 and 30 capitals and digits", List.of(with(paid(worker), "utr", random(6)),
                with(paid(worker), "utr", "Z" + random(29))));
    }

    @Test
    void withdrawal_keepsEachStepsTimeAndTheUtr_inStepWithTheStatus() {
        assertRefusedBy("chk_wallet_withdrawal_processing_at", with(requested(worker), "processing_at", NOW));
        assertRefusedBy("chk_wallet_withdrawal_processing_at", with(processing(worker), "processing_at", null));
        assertRefusedBy("chk_wallet_withdrawal_paid_at", with(paid(worker), "paid_at", null));
        assertRefusedBy("chk_wallet_withdrawal_paid_at", with(processing(worker), "paid_at", NOW));
        assertRefusedBy("chk_wallet_withdrawal_utr_when_paid", with(paid(worker), "utr", null));
        assertRefusedBy("chk_wallet_withdrawal_utr_when_paid", with(processing(worker), "utr", "UTR" + random(9)));
        assertRefusedBy("chk_wallet_withdrawal_closed_at", with(rejected(worker), "closed_at", null));
        assertRefusedBy("chk_wallet_withdrawal_closed_at", with(cancelled(worker), "closed_at", null));
        assertRefusedBy("chk_wallet_withdrawal_closed_at", with(paid(worker), "closed_at", NOW));
    }

    @Test
    void withdrawal_needsACloseReason_whenFailedReturnedOrRejected_butNotWhenCancelled() {
        assertRefusedBy("chk_wallet_withdrawal_close_reason", with(failed(worker), "close_reason", null));
        assertRefusedBy("chk_wallet_withdrawal_close_reason", with(returned(worker), "close_reason", "  "));
        assertRefusedBy("chk_wallet_withdrawal_close_reason", with(rejected(worker), "close_reason", null));
        assertAllowed("a cancel with a reason", with(cancelled(worker), "close_reason", "Asked by mistake"));
    }

    /** The two-person rule's backstop: the requester never does a later step, except cancelling. */
    @Test
    void withdrawal_refusesTheRequester_forEveryStepButCancel() {
        assertRefusedBy("chk_wallet_withdrawal_processing_not_requester",
                with(processing(worker), "processing_by_admin_id", requester));
        assertRefusedBy("chk_wallet_withdrawal_paid_not_requester", with(paid(worker), "paid_by_admin_id", requester));
        assertRefusedBy("chk_wallet_withdrawal_closed_not_requester",
                with(failed(worker), "closed_by_admin_id", requester));
        assertRefusedBy("chk_wallet_withdrawal_closed_not_requester",
                with(returned(worker), "closed_by_admin_id", requester));
        assertRefusedBy("chk_wallet_withdrawal_closed_not_requester",
                with(rejected(worker), "closed_by_admin_id", requester));
        assertAllowed("the requester cancels it", cancelled(worker));
    }

    @Test
    void oneOpenWithdrawalPerWorker() {
        assertRefusedByUnique(OPEN_PER_WORKER, List.of(requested(worker), requested(worker)));
        assertRefusedByUnique(OPEN_PER_WORKER, List.of(requested(worker), processing(worker)));
        assertAllowed("one open withdrawal next to paid and closed ones", List.of(requested(worker), paid(worker),
                failed(worker), returned(worker), rejected(worker), cancelled(worker)));
        assertAllowed("one open withdrawal for each worker", List.of(requested(worker), processing(otherWorker)));
    }

    @Test
    void theReferenceAndTheUtr_areUnique() {
        Map<String, Object> first = paid(worker);

        assertRefusedByUnique("uq_wallet_withdrawal_reference",
                List.of(first, with(cancelled(worker), "reference_number", first.get("reference_number"))));
        assertRefusedByUnique("uq_wallet_withdrawal_utr", List.of(first, with(paid(worker), "utr", first.get("utr"))));
    }

    /** The column holds what the worker PII converter writes (AES-GCM, Base64), never the account number itself. */
    @Test
    void theAccountNumberColumn_holdsTheCiphertext() {
        String ciphertext = accountNumberConverter.convertToDatabaseColumn(ACCOUNT_NUMBER);
        Map<String, Object> row = with(requested(worker), "bank_account_number", ciphertext);

        String stored = readInRolledBackTransaction(() -> {
            insert(WITHDRAWAL, row);
            return jdbc.queryForObject("SELECT bank_account_number FROM wallet_withdrawal WHERE id = ?", String.class,
                    row.get("id"));
        });

        assertThat(stored).isEqualTo(ciphertext).doesNotContain(ACCOUNT_NUMBER).hasSizeLessThanOrEqualTo(255);
        assertThat(accountNumberConverter.convertToEntityAttribute(stored)).isEqualTo(ACCOUNT_NUMBER);
    }

    // ================================================================================== wallet_setting

    @Test
    void setting_hasTheColumnsAndTheOneLiveValueIndex() {
        assertColumn(SETTING, "id", "uuid", null, false);
        assertColumn(SETTING, "setting_key", "character varying", 40, false);
        assertNumericColumn(SETTING, "setting_value", 14, 2, false);
        assertColumn(SETTING, "effective_from", "date", null, false);
        assertColumn(SETTING, "status", "character varying", 20, false);
        assertThat(column(SETTING, "status").get("column_default")).isEqualTo("'ACTIVE'::character varying");
        assertColumn(SETTING, "reason", "character varying", 500, false);
        assertColumn(SETTING, "version", "bigint", null, false);
        assertThat(indexDefinition(SETTING, "uq_wallet_setting_key_effective_active")).singleElement().asString()
                .startsWith("CREATE UNIQUE INDEX").contains("(setting_key, effective_from)").contains("'ACTIVE'");
    }

    /** The database keeps each key's hard floor and refuses an unknown key; the upper limits are the code's. */
    @Test
    void setting_keepsTheHardFloors_andNoUpperLimit() {
        assertRefusedBy("chk_wallet_setting_value", setting("MIN_WITHDRAWAL_AMOUNT", "0.00"));
        assertRefusedBy("chk_wallet_setting_value", setting("FREE_WITHDRAWALS_PER_MONTH", "1.50"));
        assertRefusedBy("chk_wallet_setting_value", setting("FREE_WITHDRAWALS_PER_MONTH", "-1"));
        assertRefusedBy("chk_wallet_setting_value", setting("EXTRA_WITHDRAWAL_CHARGE", "-0.01"));
        assertRefusedBy("chk_wallet_setting_value", setting("SOME_FUTURE_KEY", "1.00"));
        assertRefusedBy("chk_wallet_setting_reason", with(setting("EXTRA_WITHDRAWAL_CHARGE", "5.00"), "reason", " "));
        assertRefusedBy("chk_wallet_setting_status", with(setting("EXTRA_WITHDRAWAL_CHARGE", "5.00"), "status", "DRAFT"));

        LocalDate later = FAR_FUTURE.plusDays(1);
        assertAllowed("each floor itself, and values above the code's limits", List.of(
                setting("MIN_WITHDRAWAL_AMOUNT", "0.01"),
                with(setting("MIN_WITHDRAWAL_AMOUNT", "5000000.00"), "effective_from", later),
                setting("FREE_WITHDRAWALS_PER_MONTH", "0"),
                with(setting("FREE_WITHDRAWALS_PER_MONTH", "1000"), "effective_from", later),
                setting("EXTRA_WITHDRAWAL_CHARGE", "0.00"),
                with(setting("EXTRA_WITHDRAWAL_CHARGE", "50000.00"), "effective_from", later)));
    }

    @Test
    void setting_hasOneLiveValuePerKeyAndDate_aCancelledOneFreesTheDate() {
        assertRefusedByUnique("uq_wallet_setting_key_effective_active",
                List.of(setting("EXTRA_WITHDRAWAL_CHARGE", "5.00"), setting("EXTRA_WITHDRAWAL_CHARGE", "6.00")));
        assertAllowed("a live value next to cancelled ones on the same date", List.of(
                with(setting("EXTRA_WITHDRAWAL_CHARGE", "5.00"), "status", "CANCELLED"),
                with(setting("EXTRA_WITHDRAWAL_CHARGE", "6.00"), "status", "CANCELLED"),
                setting("EXTRA_WITHDRAWAL_CHARGE", "7.00")));
        assertAllowed("other keys on the same date", List.of(setting("EXTRA_WITHDRAWAL_CHARGE", "5.00"),
                setting("MIN_WITHDRAWAL_AMOUNT", "5.00"), setting("FREE_WITHDRAWALS_PER_MONTH", "5")));
    }

    @Test
    void setting_seedsTheThreeStartingValues_andEveryStoredKeyIsKnown() {
        String owner = "Starting value (wallet v1 plan §6, owner decision of 29 Dec 2026)";
        List<Map<String, Object>> seeds = jdbc.queryForList("SELECT setting_key, setting_value, status, reason, "
                + "created_by, version FROM wallet_setting WHERE effective_from = DATE '2026-01-01' ORDER BY setting_key");

        assertThat(seeds).extracting(r -> r.get("setting_key"), r -> r.get("setting_value"), r -> r.get("status"),
                r -> r.get("reason"), r -> r.get("created_by"), r -> r.get("version")).containsExactly(
                tuple("EXTRA_WITHDRAWAL_CHARGE", new BigDecimal("0.00"), "ACTIVE", owner, "system", 0L),
                tuple("FREE_WITHDRAWALS_PER_MONTH", new BigDecimal("4.00"), "ACTIVE", owner, "system", 0L),
                tuple("MIN_WITHDRAWAL_AMOUNT", new BigDecimal("1.00"), "ACTIVE",
                        "Starting value (wallet v1 plan §6): no real minimum until an admin sets one", "system", 0L));
        // A stored key the enum doesn't know would break every settings read.
        assertThat(jdbc.queryForList("SELECT DISTINCT setting_key FROM wallet_setting", String.class))
                .isSubsetOf(Arrays.stream(WalletSettingKey.values()).map(Enum::name).toList());
    }

    // ================================================================================== permissions

    @Test
    void thePermissions_areSeeded_andGrantedToNoRoleAMigrationMade() {
        assertThat(jdbc.queryForList("SELECT code, module, action, label FROM admin_permission "
                + "WHERE code LIKE 'wallet.%' ORDER BY code"))
                .extracting(r -> r.get("code"), r -> r.get("module"), r -> r.get("action"), r -> r.get("label"))
                .containsExactly(
                        tuple("wallet.payout", "wallet", "payout",
                                "Pay withdrawals: take to the bank, mark paid, failed or returned, reject"),
                        tuple("wallet.view", "wallet", "view", "View worker earnings, withdrawals and wallet settings"),
                        tuple("wallet.withdraw", "wallet", "withdraw", "Request or cancel a withdrawal for a worker"));
        // Roles a migration made are created_by 'system'; test roles are made by a signed-in test admin.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_role_permission rp "
                + "JOIN admin_role r ON r.id = rp.role_id JOIN admin_permission p ON p.id = rp.permission_id "
                + "WHERE p.code LIKE 'wallet.%' AND r.created_by = 'system'", Integer.class)).isZero();
    }

    // ================================================================================== rows

    /** A valid REQUESTED withdrawal of ₹100.00 with no charge, asked for by {@link #requester}. */
    private Map<String, Object> requested(UUID workerId) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("reference_number", "IT" + random(10));
        row.put("worker_id", workerId);
        row.put("amount", new BigDecimal("100.00"));
        row.put("charge_amount", new BigDecimal("0.00"));
        row.put("bank_amount", new BigDecimal("100.00"));
        row.put("month_sequence", 1);
        row.put("free_count_at_request", 4);
        row.put("status", "REQUESTED");
        row.put("requested_via", "ADMIN");
        row.put("payout_method", "MANUAL");
        row.put("bank_account_number", accountNumberConverter.convertToDatabaseColumn(ACCOUNT_NUMBER));
        row.put("bank_account_last4", "5678");
        row.put("bank_ifsc", "HDFC0001234");
        row.put("bank_holder_name", "Wallet IT Worker");
        row.put("bank_name", "HDFC Bank");
        row.put("requested_by_admin_id", requester);
        row.put("requested_at", NOW);
        return row;
    }

    /** Taken to the bank by {@link #payer}. */
    private Map<String, Object> processing(UUID workerId) {
        Map<String, Object> row = requested(workerId);
        row.put("status", "PROCESSING");
        row.put("processing_by_admin_id", payer);
        row.put("processing_at", NOW.plusHours(1));
        return row;
    }

    /** Paid by {@link #payer}, with a UTR of its own. */
    private Map<String, Object> paid(UUID workerId) {
        Map<String, Object> row = processing(workerId);
        row.put("status", "PAID");
        row.put("paid_by_admin_id", payer);
        row.put("paid_at", NOW.plusHours(2));
        row.put("utr", "UTR" + random(12));
        return row;
    }

    private Map<String, Object> failed(UUID workerId) {
        return closed(processing(workerId), "FAILED", payer, "The bank refused the account");
    }

    private Map<String, Object> returned(UUID workerId) {
        return closed(paid(workerId), "RETURNED", payer, "The bank sent the money back");
    }

    private Map<String, Object> rejected(UUID workerId) {
        return closed(requested(workerId), "REJECTED", payer, "The worker asked twice");
    }

    /** Cancelled by its own requester (allowed), with no reason (optional for a cancel). */
    private Map<String, Object> cancelled(UUID workerId) {
        return closed(requested(workerId), "CANCELLED", requester, null);
    }

    private static Map<String, Object> closed(Map<String, Object> row, String status, UUID by, String reason) {
        Map<String, Object> changed = new LinkedHashMap<>(row);
        changed.put("status", status);
        changed.put("closed_by_admin_id", by);
        changed.put("closed_at", NOW.plusHours(3));
        changed.put("close_reason", reason);
        return changed;
    }

    private static Map<String, Object> amounts(Map<String, Object> row, String amount, String charge, String bank) {
        Map<String, Object> changed = new LinkedHashMap<>(row);
        changed.put("amount", new BigDecimal(amount));
        changed.put("charge_amount", new BigDecimal(charge));
        changed.put("bank_amount", new BigDecimal(bank));
        return changed;
    }

    /** A live wallet setting row dated {@link #FAR_FUTURE}. */
    private static Map<String, Object> setting(String key, String value) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("setting_key", key);
        row.put("setting_value", new BigDecimal(value));
        row.put("effective_from", FAR_FUTURE);
        row.put("status", "ACTIVE");
        row.put("reason", "Migration test");
        return row;
    }

    /** A copy of {@code row} with one column changed; {@code null} leaves the column out (NULL, or its default). */
    private static Map<String, Object> with(Map<String, Object> row, String column, Object value) {
        Map<String, Object> changed = new LinkedHashMap<>(row);
        changed.put(column, value);
        return changed;
    }

    /** {@code length} random capitals and digits (0-9, A-F), at most 32. */
    private static String random(int length) {
        return UUID.randomUUID().toString().replace("-", "").substring(0, length).toUpperCase(Locale.ROOT);
    }

    private static String tableOf(Map<String, Object> row) {
        if (row.containsKey("last_source")) {
            return NEGATIVE;
        }
        return row.containsKey("setting_key") ? SETTING : WITHDRAWAL;
    }

    // ================================================================================== V100: wallet_negative_balance

    @Test
    void negativeBalance_hasTheColumnsOfThePlan_keyedByTheWorker() {
        assertColumn(NEGATIVE, "worker_id", "uuid", null, false);
        assertColumn(NEGATIVE, "first_seen_at", "timestamp with time zone", null, false);
        assertNumericColumn(NEGATIVE, "last_balance", 14, 2, false);
        assertColumn(NEGATIVE, "last_source", "character varying", 40, false);
        assertColumn(NEGATIVE, "updated_at", "timestamp with time zone", null, false);
        assertThat(constraintDefinition(NEGATIVE, "wallet_negative_balance_pkey")).singleElement().asString()
                .isEqualTo("PRIMARY KEY (worker_id)");
        assertThat(indexDefinition(NEGATIVE, "idx_wallet_negative_balance_first_seen")).singleElement().asString()
                .contains("(first_seen_at, worker_id)");
    }

    /** Only a balance below zero, with a source; one row per worker. */
    @Test
    void negativeBalance_holdsOnlyBalancesBelowZero_withASource_oncePerWorker() {
        assertAllowed("a balance of -0.01", negativeRow(worker, "-0.01", "MONTH_RELEASE"));
        assertRefusedBy("chk_wallet_negative_balance_below_zero", negativeRow(worker, "0.00", "MONTH_RELEASE"));
        assertRefusedBy("chk_wallet_negative_balance_below_zero", negativeRow(worker, "12.50", "MONTH_RELEASE"));
        assertRefusedBy("chk_wallet_negative_balance_source", negativeRow(worker, "-1.00", "  "));
        assertRefusedByUnique("wallet_negative_balance_pkey", List.of(negativeRow(worker, "-1.00", "CORRECTION"),
                negativeRow(worker, "-2.00", "WALLET_CHECK")));
    }

    /** Derived data: the row goes with its worker (only tests hard-delete a worker). */
    @Test
    void negativeBalance_goesWithItsWorker() {
        assertThat(jdbc.queryForObject("SELECT c.confdeltype::text FROM pg_constraint c "
                + "WHERE c.conrelid = ?::text::regclass AND c.contype = 'f'", String.class, NEGATIVE))
                .as("ON DELETE CASCADE").isEqualTo("c");
    }

    private Map<String, Object> negativeRow(UUID workerId, String balance, String source) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("worker_id", workerId);
        row.put("first_seen_at", NOW);
        row.put("last_balance", new BigDecimal(balance));
        row.put("last_source", source);
        row.put("updated_at", NOW);
        return row;
    }

    // ================================================================================== the checks

    /** Inserts the row's columns that have a value (a column with {@code null} is left out). */
    private void insert(String table, Map<String, Object> row) {
        List<String> columns = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        row.forEach((column, value) -> {
            if (value != null) {
                columns.add(column);
                values.add(value);
            }
        });
        String sql = "INSERT INTO " + table + " (" + String.join(", ", columns) + ") VALUES ("
                + String.join(", ", Collections.nCopies(columns.size(), "?")) + ")";
        assertThat(jdbc.update(sql, values.toArray())).isOne();
    }

    /** Asserts that inserting {@code row} (rolled back) breaks exactly the CHECK {@code constraint}. */
    private void assertRefusedBy(String constraint, Map<String, Object> row) {
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> insert(tableOf(row), row)));
        assertThat(thrown).as(constraint + " for " + row).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(constraint + " for " + row).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).as("the rule that refused " + row).isEqualTo(constraint);
    }

    /** Asserts that inserting these rows one after another (rolled back) breaks the unique key {@code constraint}. */
    private void assertRefusedByUnique(String constraint, List<Map<String, Object>> rows) {
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(
                () -> rows.forEach(row -> insert(tableOf(row), row))));
        assertThat(thrown).as(constraint).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(constraint).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).as("the key that refused the rows").isEqualTo(constraint);
    }

    /** Asserts that inserting {@code row} (rolled back) breaks no rule. */
    private void assertAllowed(String what, Map<String, Object> row) {
        assertAllowed(what, List.of(row));
    }

    /** Asserts that inserting these rows one after another (rolled back) breaks no rule. */
    private void assertAllowed(String what, List<Map<String, Object>> rows) {
        assertThatCode(() -> inRolledBackTransaction(() -> rows.forEach(row -> insert(tableOf(row), row))))
                .as(what).doesNotThrowAnyException();
    }

    /** Asserts the column's type, length (for text) and nullability in the application's schema. */
    private void assertColumn(String table, String column, String dataType, Integer maxLength, boolean nullable) {
        Map<String, Object> actual = column(table, column);
        assertThat(actual.get("data_type")).as(table + "." + column).isEqualTo(dataType);
        assertThat(actual.get("character_maximum_length")).as(table + "." + column + " length").isEqualTo(maxLength);
        assertThat(actual.get("is_nullable")).as(table + "." + column + " nullable").isEqualTo(nullable ? "YES" : "NO");
    }

    /** Asserts a NUMERIC(precision, scale) column and its nullability. */
    private void assertNumericColumn(String table, String column, int precision, int scale, boolean nullable) {
        Map<String, Object> actual = column(table, column);
        assertThat(actual.get("data_type")).as(table + "." + column).isEqualTo("numeric");
        assertThat(actual.get("numeric_precision")).as(table + "." + column + " precision").isEqualTo(precision);
        assertThat(actual.get("numeric_scale")).as(table + "." + column + " scale").isEqualTo(scale);
        assertThat(actual.get("is_nullable")).as(table + "." + column + " nullable").isEqualTo(nullable ? "YES" : "NO");
    }

    /** The column's type, length, precision, scale, nullability and default in the application's schema. */
    private Map<String, Object> column(String table, String column) {
        return jdbc.queryForMap("SELECT data_type, character_maximum_length, numeric_precision, numeric_scale, "
                + "is_nullable, column_default FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", table, column);
    }

    /** The table's constraint {@code name} as {@code pg_get_constraintdef} prints it; empty when it is missing. */
    private List<String> constraintDefinition(String table, String name) {
        return jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conrelid = ?::text::regclass AND conname = ?", String.class, table, name);
    }

    /** The definition of the table's index {@code name} ({@code pg_indexes}); empty when it is missing. */
    private List<String> indexDefinition(String table, String name) {
        return jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE schemaname = current_schema() "
                + "AND tablename = ? AND indexname = ?", String.class, table, name);
    }

    /** Runs {@code work} in a new transaction that is rolled back at the end, whether it fails or not. */
    private void inRolledBackTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            work.run();
        });
    }

    /** {@link #inRolledBackTransaction(Runnable)} that returns what {@code work} read before the rollback. */
    private <T> T readInRolledBackTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            status.setRollbackOnly();
            return work.get();
        });
    }

    /**
     * The PostgreSQL error behind {@code thrown}: its SQL state and constraint name, which (unlike the message text)
     * don't depend on the server's language.
     */
    private static ServerErrorMessage serverError(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
                return psql.getServerErrorMessage();
            }
        }
        throw new AssertionError("Expected a PostgreSQL error, got: " + thrown);
    }

    private UUID newAdmin(String fullName) {
        String unique = random(8).toLowerCase(Locale.ROOT);
        UUID id = adminUsers.save(new AdminUser("wallet-it-" + unique, "wallet-it-" + unique + "@example.com",
                passwordEncoder.encode("Whatever@123"), fullName, null, false, false)).getId();
        adminIds.add(id);
        return id;
    }
}
