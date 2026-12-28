package in.anytimework.atwbackend.payroll.changenotice;

import in.anytimework.atwbackend.notification.application.RenderedEmail;
import in.anytimework.atwbackend.notification.application.TemplateRenderer;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeStatus;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNotice;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRecipient;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRecipientRepository;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRepository;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The schema V88 ({@code V88__payroll_change_notices.sql}, payroll redesign step 2d) leaves on the real database, read
 * from the catalog and proven with rows:
 *
 * <ul>
 *   <li>{@code payroll_change_notice}: one row per change and notice kind, with its CHECKs (the three source kinds, the
 *       three notice kinds, PENDING/DONE with {@code completed_at} set exactly when DONE, a count never below zero, a
 *       title that isn't blank, a REMINDER never late), its indexes (the list's newest first, the reminder job's
 *       partial one) and the repository's insert-if-absent.</li>
 *   <li>{@code payroll_change_notice_recipient}: one row per notice and company, its count never below zero, and the
 *       RESTRICT links to the notice and the company.</li>
 *   <li>{@code email_template} PAYROLL_CHANGE_NOTICE: active, and rendered by the real {@link TemplateRenderer} with
 *       sample variables: every value escaped, the optional parts left out when empty.</li>
 * </ul>
 *
 * <p>Each refused row breaks only the rule it is about (PostgreSQL reports the first CHECK that fails, in the order of
 * their names). Every row, the company and industry the recipients point at included, is written inside a transaction
 * that is always rolled back, so this test commits nothing.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class V88MigrationIntegrationTest {

    /** PostgreSQL's SQL states for a broken CHECK and a duplicate unique key. */
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";
    /** A delete a RESTRICT foreign key refuses: restrict_violation, or foreign_key_violation on some servers. */
    private static final List<String> RESTRICTED_DELETE = List.of("23001", "23503");

    private static final String NOTICE = "payroll_change_notice";
    private static final String RECIPIENT = "payroll_change_notice_recipient";
    private static final LocalDate APRIL_1 = LocalDate.of(2027, 4, 1);

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private PayrollChangeNoticeRepository notices;
    @Autowired
    private PayrollChangeNoticeRecipientRepository recipients;
    @Autowired
    private TemplateRenderer renderer;

    // ================================================================================================= the catalog

    @Test
    void theTables_haveTheirColumns() {
        assertColumn(NOTICE, "source_kind", "character varying", 30, false);
        assertColumn(NOTICE, "source_id", "uuid", null, false);
        assertColumn(NOTICE, "notice_kind", "character varying", 20, false);
        assertColumn(NOTICE, "effective_from", "date", null, false);
        assertColumn(NOTICE, "late_notice", "boolean", null, false);
        assertColumn(NOTICE, "title", "character varying", 200, false);
        assertColumn(NOTICE, "status", "character varying", 20, false);
        assertColumn(NOTICE, "companies_notified", "integer", null, false);
        assertColumn(NOTICE, "last_summary", "character varying", 500, true);
        assertColumn(NOTICE, "completed_at", "timestamp with time zone", null, true);
        assertColumn(RECIPIENT, "notice_id", "uuid", null, false);
        assertColumn(RECIPIENT, "company_id", "uuid", null, false);
        assertColumn(RECIPIENT, "company_name", "character varying", 255, false);
        assertColumn(RECIPIENT, "email", "character varying", 320, false);
        assertColumn(RECIPIENT, "vacancy_count", "integer", null, false);
        assertColumn(RECIPIENT, "queued_at", "timestamp with time zone", null, false);
    }

    @Test
    void theKeysAndIndexes_areThere() {
        assertThat(constraintDefinition(NOTICE, "uq_payroll_change_notice"))
                .containsExactly("UNIQUE (source_kind, source_id, notice_kind)");
        assertThat(constraintDefinition(RECIPIENT, "uq_payroll_change_notice_recipient"))
                .containsExactly("UNIQUE (notice_id, company_id)");
        assertThat(single(constraintDefinition(NOTICE, "chk_payroll_change_notice_done")))
                .contains("'DONE'").contains("completed_at IS NOT NULL");
        assertThat(single(indexDefinition(NOTICE, "idx_payroll_change_notice_created")))
                .contains("(created_at DESC)");
        assertThat(single(indexDefinition(NOTICE, "idx_payroll_change_notice_due")))
                .contains("(effective_from)").contains("WHERE").contains("'CHANGE'").contains("late_notice");
        assertThat(single(indexDefinition(RECIPIENT, "idx_payroll_change_notice_recipient_company")))
                .contains("(company_id)");
        assertThat(foreignKeyDeleteRules(RECIPIENT, NOTICE)).as("RESTRICT").containsExactly("r");
        assertThat(foreignKeyDeleteRules(RECIPIENT, "company")).as("RESTRICT").containsExactly("r");
    }

    // ================================================================================================ the checks

    @Test
    void aNotice_breaksEachCheckOnItsOwn() {
        assertRefusedBy("chk_payroll_change_notice_source_kind", NOTICE,
                notice(row -> row.put("source_kind", "VACANCY")));
        assertRefusedBy("chk_payroll_change_notice_notice_kind", NOTICE,
                notice(row -> row.put("notice_kind", "LATER")));
        assertRefusedBy("chk_payroll_change_notice_status", NOTICE, notice(row -> row.put("status", "SENT")));
        assertRefusedBy("chk_payroll_change_notice_companies_notified", NOTICE,
                notice(row -> row.put("companies_notified", -1)));
        assertRefusedBy("chk_payroll_change_notice_title_not_blank", NOTICE, notice(row -> row.put("title", "   ")));
        assertRefusedBy("chk_payroll_change_notice_done", NOTICE, notice(row -> row.put("status", "DONE")));
        assertRefusedBy("chk_payroll_change_notice_done", NOTICE,
                notice(row -> row.put("completed_at", Timestamp.from(Instant.now()))));
        assertRefusedBy("chk_payroll_change_notice_reminder_not_late", NOTICE, notice(row -> {
            row.put("notice_kind", "REMINDER");
            row.put("late_notice", true);
        }));
    }

    @Test
    void theAllowedNotices_breakNoRule() {
        UUID source = UUID.randomUUID();
        assertAllowed(() -> {
            insert(NOTICE, notice(row -> row.put("source_id", source)));
            insert(NOTICE, notice(row -> {
                row.put("source_id", source);
                row.put("notice_kind", "REMINDER");
                row.put("status", "DONE");
                row.put("completed_at", Timestamp.from(Instant.now()));
                row.put("companies_notified", 3);
                row.put("last_summary", "Queued 3 emails.");
            }));
            insert(NOTICE, notice(row -> {
                row.put("source_id", source);
                row.put("notice_kind", "WITHDRAWN");
            }));
            insert(NOTICE, notice(row -> {
                row.put("source_kind", "MINIMUM_WAGE_RATE");
                row.put("late_notice", true);
            }));
            insert(NOTICE, notice(row -> row.put("source_kind", "PAYROLL_SETTING")));
        });
    }

    @Test
    void aChange_hasOneNoticeOfEachKind_andACompanyIsToldOncePerNotice() {
        UUID source = UUID.randomUUID();
        Throwable twice = catchThrowable(() -> inRolledBackTransaction(() -> {
            insert(NOTICE, notice(row -> row.put("source_id", source)));
            insert(NOTICE, notice(row -> row.put("source_id", source)));
        }));
        assertThat(serverError(twice).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(twice).getConstraint()).isEqualTo("uq_payroll_change_notice");

        Throwable toldTwice = catchThrowable(() -> inRolledBackTransaction(() -> {
            UUID company = company();
            UUID notice = UUID.randomUUID();
            insert(NOTICE, notice(row -> row.put("id", notice)));
            insert(RECIPIENT, recipient(notice, company, row -> { }));
            insert(RECIPIENT, recipient(notice, company, row -> { }));
        }));
        assertThat(serverError(toldTwice).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(toldTwice).getConstraint()).isEqualTo("uq_payroll_change_notice_recipient");
    }

    @Test
    void aRecipient_neverCountsBelowZero() {
        assertRefusedBy("chk_payroll_change_notice_recipient_vacancy_count", () -> {
            UUID company = company();
            UUID notice = UUID.randomUUID();
            insert(NOTICE, notice(row -> row.put("id", notice)));
            insert(RECIPIENT, recipient(notice, company, row -> row.put("vacancy_count", -1)));
        });
    }

    @Test
    void aNoticeOrCompanyThatWasTold_cantBeDeleted() {
        assertDeleteRefused(NOTICE, (notice, company) -> jdbc.update("DELETE FROM payroll_change_notice WHERE id = ?",
                notice));
        assertDeleteRefused("company", (notice, company) -> jdbc.update("DELETE FROM company WHERE id = ?", company));
    }

    // ============================================================================================ the repositories

    /**
     * The repositories' insert-if-absent add a row once (1, then 0), the rows read back through the entities as PENDING
     * with nobody told, and the entity's DONE passes the CHECKs.
     */
    @Test
    void insertIfAbsent_addsEachRowOnce() {
        assertAllowed(() -> {
            UUID source = UUID.randomUUID();
            assertThat(notices.insertIfAbsent("MINIMUM_WAGE_RATE", source, "CHANGE", APRIL_1, false,
                    "Minimum wage change: Rajasthan · Unskilled")).isOne();
            assertThat(notices.insertIfAbsent("MINIMUM_WAGE_RATE", source, "CHANGE", APRIL_1, false, "Again"))
                    .as("a second run adds nothing").isZero();
            PayrollChangeNotice notice = notices.findBySourceKindAndSourceIdAndNoticeKind(
                    ChangeSourceKind.MINIMUM_WAGE_RATE, source, ChangeNoticeKind.CHANGE).orElseThrow();
            assertThat(notice.getStatus()).isEqualTo(ChangeNoticeStatus.PENDING);
            assertThat(notice.getTitle()).as("the first run's title is kept")
                    .isEqualTo("Minimum wage change: Rajasthan · Unskilled");
            assertThat(notice.getCompaniesNotified()).isZero();
            assertThat(notice.getCompletedAt()).isNull();
            assertThat(notices.existsBySourceKindAndSourceIdAndNoticeKind(ChangeSourceKind.MINIMUM_WAGE_RATE, source,
                    ChangeNoticeKind.WITHDRAWN)).isFalse();

            UUID company = company();
            assertThat(recipients.insertIfAbsent(notice.getId(), company, "Acme", "owner@acme.example", 2)).isOne();
            assertThat(recipients.insertIfAbsent(notice.getId(), company, "Acme", "owner@acme.example", 2)).isZero();
            List<PayrollChangeNoticeRecipient> told = recipients.findByNoticeIdOrderByCompanyNameAscCompanyIdAsc(
                    notice.getId());
            assertThat(told).singleElement().satisfies(r -> {
                assertThat(r.getCompanyId()).isEqualTo(company);
                assertThat(r.getEmail()).isEqualTo("owner@acme.example");
                assertThat(r.getVacancyCount()).isEqualTo(2);
                assertThat(r.getQueuedAt()).isNotNull();
            });
            assertThat(recipients.countByNoticeId(notice.getId())).isOne();

            notice.markDone(Instant.now(), 1, "Queued 1 email.");
            notices.saveAndFlush(notice);
        });
    }

    // ================================================================================================ the template

    @Test
    void theTemplate_isActive_andRendersEveryPartEscaped() {
        Map<String, Object> template = jdbc.queryForMap("SELECT subject, body_html, active FROM email_template "
                + "WHERE code = 'PAYROLL_CHANGE_NOTICE' AND locale = 'en'");
        assertThat(template.get("active")).isEqualTo(true);
        assertThat(template.get("subject")).isEqualTo("[(${subject})]");

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("subject", "Anytime Work: Minimum wage change: Rajasthan · Unskilled from 1 Apr 2027");
        variables.put("ownerName", "Asha <Rao>");
        variables.put("companyName", "Acme & Sons");
        variables.put("intro", "From 1 Apr 2027, this change applies to your vacancies on Anytime Work:");
        variables.put("changes", List.of("Minimum wage: ₹300.00 → ₹350.00 a day", "Second <line>"));
        variables.put("reason", "Notification 12/2027");
        variables.put("vacancies", List.of("VAC-0001", "VAC-0002"));
        variables.put("moreVacancies", "and 3 more");
        variables.put("closing", "No action is needed. This is an automatic message from Anytime Work.");

        RenderedEmail email = renderer.render((String) template.get("subject"), (String) template.get("body_html"),
                variables, Locale.ENGLISH);

        assertThat(email.subject())
                .isEqualTo("Anytime Work: Minimum wage change: Rajasthan · Unskilled from 1 Apr 2027");
        String html = email.htmlBody();
        assertThat(html).doesNotContain("<Rao>").doesNotContain("<line>").doesNotContain("th:");
        String text = text(html);
        assertThat(text).contains("Hi Asha &lt;Rao&gt;,").doesNotContain("Hello,");
        assertThat(text).contains("From 1 Apr 2027, this change applies to your vacancies on Anytime Work:");
        assertThat(html).contains("<li>Minimum wage: ₹300.00 → ₹350.00 a day</li>")
                .contains("<li>Second &lt;line&gt;</li>");
        assertThat(text).contains("Reason: Notification 12/2027");
        assertThat(text).contains("The vacancies of Acme &amp; Sons it applies to: VAC-0001, VAC-0002 and 3 more.");
        assertThat(text).contains("No action is needed. This is an automatic message from Anytime Work.");
    }

    @Test
    void theTemplate_leavesOutTheOptionalParts_whenEmpty() {
        Map<String, Object> template = jdbc.queryForMap("SELECT subject, body_html FROM email_template "
                + "WHERE code = 'PAYROLL_CHANGE_NOTICE' AND locale = 'en'");
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("subject", "Withdrawn: Anytime Work: GST change from 1 Apr 2027");
        variables.put("ownerName", null);
        variables.put("companyName", "Acme");
        variables.put("intro", "The change below, due from 1 Apr 2027, has been withdrawn.");
        variables.put("changes", List.of("GST: 18% → 18.5%"));
        variables.put("reason", null);
        variables.put("vacancies", List.of());
        variables.put("moreVacancies", null);
        variables.put("closing", "No action is needed.");

        RenderedEmail email = renderer.render((String) template.get("subject"), (String) template.get("body_html"),
                variables, Locale.ENGLISH);

        String text = text(email.htmlBody());
        assertThat(text).startsWith("Hello,").doesNotContain("Hi ");
        assertThat(text).doesNotContain("Reason:").doesNotContain("it applies to:").doesNotContain("more");
        assertThat(text).contains("GST: 18% → 18.5%").endsWith("No action is needed.");
    }

    // =================================================================================================== helpers

    /** A PENDING CHANGE notice about a statutory version, with {@code edit} applied. */
    private static Map<String, Object> notice(Consumer<Map<String, Object>> edit) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("source_kind", "STATUTORY_VERSION");
        row.put("source_id", UUID.randomUUID());
        row.put("notice_kind", "CHANGE");
        row.put("effective_from", APRIL_1);
        row.put("late_notice", false);
        row.put("title", "Statutory change: ESIC");
        row.put("status", "PENDING");
        row.put("companies_notified", 0);
        row.put("last_summary", null);
        row.put("completed_at", null);
        edit.accept(row);
        return row;
    }

    /** A recipient row of {@code notice} for {@code company}, with {@code edit} applied. */
    private static Map<String, Object> recipient(UUID notice, UUID company, Consumer<Map<String, Object>> edit) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("notice_id", notice);
        row.put("company_id", company);
        row.put("company_name", "Acme");
        row.put("email", "owner@acme.example");
        row.put("vacancy_count", 1);
        row.put("queued_at", Timestamp.from(Instant.now()));
        edit.accept(row);
        return row;
    }

    /** A company (with its industry) to point recipients at; call it inside the rolled-back transaction. */
    private UUID company() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        UUID industry = UUID.randomUUID();
        jdbc.update("INSERT INTO industry (id, name, code) VALUES (?, ?, ?)", industry, "V88 IT Industry " + unique,
                "V88" + unique);
        UUID company = UUID.randomUUID();
        jdbc.update("INSERT INTO company (id, company_code, name, industry_id) VALUES (?, ?, ?, ?)", company,
                "V88" + unique, "V88 IT Co " + unique, industry);
        return company;
    }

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

    /**
     * Asserts that inserting {@code row} into {@code table} (rolled back) breaks exactly the CHECK
     * {@code constraint}.
     */
    private void assertRefusedBy(String constraint, String table, Map<String, Object> row) {
        assertRefusedBy(constraint, () -> insert(table, row));
    }

    /** Asserts that {@code work} (rolled back) breaks exactly the CHECK {@code constraint}. */
    private void assertRefusedBy(String constraint, Runnable work) {
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(work));
        assertThat(thrown).as(constraint).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(constraint).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).as("the rule that refused it").isEqualTo(constraint);
    }

    /** Asserts that {@code work} (rolled back) breaks no rule. */
    private void assertAllowed(Runnable work) {
        assertThatCode(() -> inRolledBackTransaction(work)).doesNotThrowAnyException();
    }

    /**
     * Asserts that a notice with a recipient makes {@code referenced} undeletable by {@code delete}, refused by the
     * recipient table's foreign key to it (rolled back).
     */
    private void assertDeleteRefused(String referenced, BiConsumer<UUID, UUID> delete) {
        List<String> foreignKeys = jdbc.queryForList("SELECT conname::text FROM pg_constraint "
                + "WHERE conrelid = ?::text::regclass AND contype = 'f' AND confrelid = ?::text::regclass",
                String.class, RECIPIENT, referenced);
        assertThat(foreignKeys).as("the recipient's link to " + referenced).hasSize(1);
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> {
            UUID company = company();
            UUID notice = UUID.randomUUID();
            insert(NOTICE, notice(row -> row.put("id", notice)));
            insert(RECIPIENT, recipient(notice, company, row -> { }));
            delete.accept(notice, company);
        }));
        assertThat(thrown).as(referenced).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(referenced).isIn(RESTRICTED_DELETE);
        assertThat(serverError(thrown).getConstraint()).as(referenced).isEqualTo(foreignKeys.get(0));
    }

    /** Asserts the column's type, length (for text) and nullability in the application's schema. */
    private void assertColumn(String table, String column, String dataType, Integer maxLength, boolean nullable) {
        Map<String, Object> actual = jdbc.queryForMap("SELECT data_type, character_maximum_length, is_nullable "
                + "FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", table, column);
        assertThat(actual.get("data_type")).as(table + "." + column).isEqualTo(dataType);
        assertThat(actual.get("character_maximum_length")).as(table + "." + column + " length").isEqualTo(maxLength);
        assertThat(actual.get("is_nullable")).as(table + "." + column + " nullable").isEqualTo(nullable ? "YES" : "NO");
    }

    /** The table's constraint {@code name} as {@code pg_get_constraintdef} prints it; empty when it is missing. */
    private List<String> constraintDefinition(String table, String name) {
        return jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conrelid = ?::text::regclass AND conname = ?", String.class, table, name);
    }

    /** The delete rules ({@code confdeltype}) of the table's foreign keys to {@code referenced}. */
    private List<String> foreignKeyDeleteRules(String table, String referenced) {
        return jdbc.queryForList("SELECT confdeltype::text FROM pg_constraint WHERE conrelid = ?::text::regclass "
                + "AND contype = 'f' AND confrelid = ?::text::regclass", String.class, table, referenced);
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

    /** The one definition found (a missing constraint or index fails here). */
    private static String single(List<String> definitions) {
        assertThat(definitions).as("one definition").hasSize(1);
        return definitions.get(0);
    }

    /** The rendered body's text: the tags removed, the white space between them made one space. */
    private static String text(String html) {
        return html.replaceAll("<[^>]+>", "").replaceAll("\\s+", " ").strip();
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
}
