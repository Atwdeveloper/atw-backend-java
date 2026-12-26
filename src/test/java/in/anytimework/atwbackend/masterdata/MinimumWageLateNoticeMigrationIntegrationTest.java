package in.anytimework.atwbackend.masterdata;

import org.junit.jupiter.api.BeforeEach;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The schema V87 ({@code V87__minimum_wage_late_notice.sql}, payroll redesign step 2d, plan §18 AS-34) leaves on
 * {@code minimum_wage_rate}, read from the catalog and proven with rows: the columns {@code late_notice} (FALSE by
 * default), {@code reason} and {@code replaces_rate_id} (a NO ACTION link to another rate), and the three CHECKs: a
 * reason is never blank, a late government notice always has one, and only a late notice replaces a rate. A row of
 * the shape before V87 (none of the new columns named) still goes in, as the previous app version writes it while a
 * deploy rolls out.
 *
 * <p>Each refused row breaks only the rule it is about: PostgreSQL checks a row's CHECKs in the order of their names
 * and reports the first that fails, so every other rule is kept on purpose. Every row, and the skill category it
 * names, is written inside a transaction that is always rolled back, so this test leaves nothing behind. The state is
 * Rajasthan from the V17 seed (read only).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class MinimumWageLateNoticeMigrationIntegrationTest {

    /** PostgreSQL's SQL states for a broken CHECK and a broken foreign key. */
    private static final String CHECK_VIOLATION = "23514";
    private static final String FOREIGN_KEY_VIOLATION = "23503";

    private static final String TABLE = "minimum_wage_rate";
    private static final String REASON_NOT_BLANK = "chk_minimum_wage_rate_reason_not_blank";
    private static final String LATE_NOTICE_REASON = "chk_minimum_wage_rate_late_notice_reason";
    private static final String REPLACES_LATE = "chk_minimum_wage_rate_replaces_late";

    /** Any date: the database has no rule on it (the date rules live in {@code MinimumWageRateService}). */
    private static final LocalDate DAY = LocalDate.of(2026, 4, 1);
    private static final String REASON = "Labour Department notification F.7 of 5 Dec 2026, received late";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID rajasthan;

    @BeforeEach
    void readTheState() {
        rajasthan = jdbc.queryForObject("SELECT id FROM state WHERE code = 'RJ'", UUID.class);
    }

    // ================================================================================================= the catalog

    @Test
    void theNewColumns_theirLinkToAnotherRate_andTheirChecks() {
        assertColumn("late_notice", "boolean", null, false);
        assertThat(column("late_notice").get("column_default")).isEqualTo("false");
        assertColumn("reason", "character varying", 500, true);
        assertColumn("replaces_rate_id", "uuid", null, true);

        assertThat(jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conrelid = 'minimum_wage_rate'::regclass AND contype = 'f' "
                + "AND confrelid = 'minimum_wage_rate'::regclass", String.class))
                .as("one link to another rate").singleElement().asString()
                .contains("FOREIGN KEY (replaces_rate_id)").contains("minimum_wage_rate(id)");
        assertThat(jdbc.queryForList("SELECT confdeltype::text FROM pg_constraint "
                + "WHERE conrelid = 'minimum_wage_rate'::regclass AND contype = 'f' "
                + "AND confrelid = 'minimum_wage_rate'::regclass", String.class))
                .as("NO ACTION").containsExactly("a");
        for (String check : List.of(REASON_NOT_BLANK, LATE_NOTICE_REASON, REPLACES_LATE)) {
            assertThat(constraintDefinition(check)).as(check).singleElement().asString().startsWith("CHECK");
        }
    }

    // ================================================================================================== the rows

    @Test
    void aRowOfTheShapeBeforeV87_stillGoesIn_asAnOrdinaryRate() {
        inRolledBackTransaction(() -> {
            UUID id = insert(rate(skillCategory(), DAY));

            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT late_notice, reason, replaces_rate_id FROM minimum_wage_rate WHERE id = ?", id);
            assertThat(row.get("late_notice")).isEqualTo(false);
            assertThat(row.get("reason")).isNull();
            assertThat(row.get("replaces_rate_id")).isNull();
        });
    }

    @Test
    void aLateNoticeWithoutAReason_isRefused() {
        assertRefusedBy(LATE_NOTICE_REASON, () -> insert(lateNotice(skillCategory(), DAY, null)));
    }

    @Test
    void aBlankReason_isRefused_onAnyRow() {
        assertRefusedBy(REASON_NOT_BLANK, () -> insert(lateNotice(skillCategory(), DAY, "   ")));
        assertRefusedBy(REASON_NOT_BLANK, () -> insert(with(rate(skillCategory(), DAY), "reason", "  ")));
        assertRefusedBy(REASON_NOT_BLANK, () -> insert(with(rate(skillCategory(), DAY), "reason", "")));
    }

    @Test
    void replacingARate_withoutTheLateNoticeFlag_isRefused() {
        assertRefusedBy(REPLACES_LATE, () -> {
            UUID categoryId = skillCategory();
            UUID replaced = insert(with(rate(categoryId, DAY), "status", "INACTIVE"));
            insert(with(with(rate(categoryId, DAY), "reason", REASON), "replaces_rate_id", replaced));
        });
    }

    @Test
    void aLateNotice_replacesOnlyARateThatExists() {
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> insert(
                with(lateNotice(skillCategory(), DAY, REASON), "replaces_rate_id", UUID.randomUUID()))));

        assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).isEqualTo(FOREIGN_KEY_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).isEqualTo(linkToAnotherRate());
    }

    @Test
    void aLateNoticeWithAReason_mayReplaceTheRateOfItsDate_andAFutureRateMayHaveAReason() {
        assertThatCode(() -> inRolledBackTransaction(() -> {
            UUID categoryId = skillCategory();
            UUID replaced = insert(with(rate(categoryId, DAY), "status", "INACTIVE"));
            insert(with(lateNotice(categoryId, DAY, REASON), "replaces_rate_id", replaced));
            insert(lateNotice(categoryId, DAY.minusMonths(1), REASON));
            insert(with(rate(categoryId, DAY.plusMonths(6)), "reason", "Notification F.12 of 20 Dec 2026"));
        })).doesNotThrowAnyException();
    }

    /**
     * The link is NO ACTION, checked at the end of each statement: a replaced rate can't be deleted on its own, but one
     * DELETE of a late notice together with the rate it replaced goes through, as a test's clean-up does it.
     */
    @Test
    void aReplacedRate_isDeletedOnlyTogetherWithTheLateNoticeThatNamesIt() {
        Throwable alone = catchThrowable(() -> inRolledBackTransaction(() -> {
            UUID categoryId = skillCategory();
            UUID replaced = insert(with(rate(categoryId, DAY), "status", "INACTIVE"));
            insert(with(lateNotice(categoryId, DAY, REASON), "replaces_rate_id", replaced));
            jdbc.update("DELETE FROM minimum_wage_rate WHERE id = ?", replaced);
        }));
        assertThat(alone).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(alone).getSQLState()).isEqualTo(FOREIGN_KEY_VIOLATION);
        assertThat(serverError(alone).getConstraint()).isEqualTo(linkToAnotherRate());

        assertThatCode(() -> inRolledBackTransaction(() -> {
            UUID categoryId = skillCategory();
            UUID replaced = insert(with(rate(categoryId, DAY), "status", "INACTIVE"));
            UUID notice = insert(with(lateNotice(categoryId, DAY, REASON), "replaces_rate_id", replaced));
            assertThat(jdbc.update("DELETE FROM minimum_wage_rate WHERE id IN (?, ?)", replaced, notice)).isEqualTo(2);
        })).doesNotThrowAnyException();
    }

    // ================================================================================================= the helpers

    /** A new skill category for the rows to name (call it inside a rolled-back transaction). */
    private UUID skillCategory() {
        UUID id = UUID.randomUUID();
        String suffix = id.toString().substring(0, 8);
        assertThat(jdbc.update("INSERT INTO skill_category (id, name, code) VALUES (?, ?, ?)",
                id, "V87 migration test " + suffix, "V87" + suffix)).isOne();
        return id;
    }

    /** A rate row of the shape before V87: none of the new columns named, so they take their defaults. */
    private Map<String, Object> rate(UUID skillCategoryId, LocalDate effectiveFrom) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("state_id", rajasthan);
        row.put("skill_category_id", skillCategoryId);
        row.put("min_daily_rate", new BigDecimal("450.00"));
        row.put("effective_from", effectiveFrom);
        row.put("status", "ACTIVE");
        return row;
    }

    /** A late government notice row with this reason ({@code null} leaves the column out). */
    private Map<String, Object> lateNotice(UUID skillCategoryId, LocalDate effectiveFrom, String reason) {
        return with(with(rate(skillCategoryId, effectiveFrom), "late_notice", true), "reason", reason);
    }

    /** A copy of {@code row} with one column changed; {@code null} leaves the column out (NULL, or its default). */
    private static Map<String, Object> with(Map<String, Object> row, String column, Object value) {
        Map<String, Object> changed = new LinkedHashMap<>(row);
        changed.put(column, value);
        return changed;
    }

    /** Inserts the row's columns that have a value (a column with {@code null} is left out) and returns its id. */
    private UUID insert(Map<String, Object> row) {
        List<String> columns = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        row.forEach((column, value) -> {
            if (value != null) {
                columns.add(column);
                values.add(value);
            }
        });
        String sql = "INSERT INTO " + TABLE + " (" + String.join(", ", columns) + ") VALUES ("
                + String.join(", ", Collections.nCopies(columns.size(), "?")) + ")";
        assertThat(jdbc.update(sql, values.toArray())).isOne();
        return (UUID) row.get("id");
    }

    /** Asserts that {@code work} (rolled back) breaks exactly the CHECK {@code constraint}. */
    private void assertRefusedBy(String constraint, Runnable work) {
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(work));
        assertThat(thrown).as(constraint).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(constraint).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).as("the rule that refused it").isEqualTo(constraint);
    }

    /** The name of the foreign key from {@code replaces_rate_id} to another rate. */
    private String linkToAnotherRate() {
        return jdbc.queryForObject("SELECT conname::text FROM pg_constraint "
                + "WHERE conrelid = 'minimum_wage_rate'::regclass AND contype = 'f' "
                + "AND confrelid = 'minimum_wage_rate'::regclass", String.class);
    }

    /** Asserts the column's type, length (for text) and nullability in the application's schema. */
    private void assertColumn(String column, String dataType, Integer maxLength, boolean nullable) {
        Map<String, Object> actual = column(column);
        assertThat(actual.get("data_type")).as(column).isEqualTo(dataType);
        assertThat(actual.get("character_maximum_length")).as(column + " length").isEqualTo(maxLength);
        assertThat(actual.get("is_nullable")).as(column + " nullable").isEqualTo(nullable ? "YES" : "NO");
    }

    /** The column's type, length, nullability and default in the application's schema. */
    private Map<String, Object> column(String column) {
        return jdbc.queryForMap("SELECT data_type, character_maximum_length, is_nullable, column_default "
                + "FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", TABLE, column);
    }

    /** The table's constraint {@code name} as {@code pg_get_constraintdef} prints it; empty when it is missing. */
    private List<String> constraintDefinition(String name) {
        return jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conrelid = 'minimum_wage_rate'::regclass AND conname = ?", String.class, name);
    }

    /** Runs {@code work} in a new transaction that is rolled back at the end, whether it fails or not. */
    private void inRolledBackTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            work.run();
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
}
