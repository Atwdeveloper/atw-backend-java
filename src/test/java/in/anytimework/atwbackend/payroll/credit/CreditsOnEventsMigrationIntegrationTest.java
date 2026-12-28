package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The schema V79 ({@code V79__credits_on_events.sql}, payroll redesign step 1h-3) leaves on the real database, read
 * from the catalog and proven with rows that break it:
 *
 * <ul>
 *   <li>{@code payroll_credit.payroll_month} (plan §18 AP-2): a required date, always the 1st of a month and never
 *       before the month the day was worked in (two CHECKs), with the two indexes the pay slip and the month close /
 *       salary sheet / ECR read by (V82 reversed the second to (payroll_month, company_id), see
 *       {@code SalaryMoneyMigrationIntegrationTest}); the work-date indexes stay, and so does the
 *       one-credit-per-day-and-type index (V83 left corrections out of it, see
 *       {@code CorrectionMigrationIntegrationTest}).</li>
 *   <li>{@code attendance_pay_progress} (plan §18 AP-5, the settled mark): one row per assignment (a unique
 *       constraint, which the mark's upsert relies on), going with its assignment ({@code ON DELETE CASCADE}: derived
 *       progress, not financial history).</li>
 * </ul>
 *
 * <p>A row that breaks a rule is written inside a transaction that is always rolled back, so nothing it tries is ever
 * kept, even if a rule were missing. A CHECK or NOT NULL constraint holds for every row version written, by an INSERT
 * or an UPDATE, so the {@code payroll_credit} rules are tried by updating one real credit (made through
 * {@link PayrollCreditIngestionService#ingestDay} from {@link CreditTestFixture}'s data) rather than by inserting a
 * hand-built copy of its twenty-odd columns and foreign keys. V79's data change (cancelling the pending requests on
 * credited days, AP-6) ran once when the migration was applied and can't be replayed here.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CreditsOnEventsMigrationIntegrationTest {

    private static final String IS_MONTH_START = "chk_payroll_credit_payroll_month_is_month_start";
    private static final String NOT_BEFORE_WORK_MONTH = "chk_payroll_credit_payroll_month_not_before_work_month";
    private static final String ONE_MARK_PER_ASSIGNMENT = "uq_attendance_pay_progress_vacancy_application";
    /** PostgreSQL's SQL states for a broken CHECK and a NOT NULL column. */
    private static final String CHECK_VIOLATION = "23514";
    private static final String NOT_NULL_VIOLATION = "23502";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private CreditTestFixture fx;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ===================================================================================== payroll_month

    @Test
    void payrollMonthIsARequiredDate() {
        Map<String, Object> column = column("payroll_credit", "payroll_month");
        assertThat(column.get("data_type")).isEqualTo("date");
        assertThat(column.get("is_nullable")).isEqualTo("NO");
    }

    /**
     * Both CHECKs exist and each refuses the row it is about: 15 Oct is not the 1st of a month, and September is before
     * the October day was worked. A missing month is refused too. A later month - where a credit made after its work
     * month was fully closed is paid - is allowed. Every change is rolled back: the credit keeps October.
     */
    @Test
    void theTwoPayrollMonthChecksRefuseABadMonth_whileALaterMonthIsAllowed() {
        assertThat(constraintDefinition("payroll_credit", IS_MONTH_START)).singleElement().asString()
                .startsWith("CHECK");
        assertThat(constraintDefinition("payroll_credit", NOT_BEFORE_WORK_MONTH)).singleElement().asString()
                .startsWith("CHECK");
        CreditRow credit = aCreditOnOctober1();
        assertThat(credit.payrollMonth()).isEqualTo(OCT_1);

        Throwable notMonthStart = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(
                "UPDATE payroll_credit SET payroll_month = DATE '2026-10-15' WHERE id = ?", credit.id())));
        assertThat(notMonthStart).as("not the 1st of a month").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(notMonthStart).getSQLState()).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(notMonthStart).getConstraint()).isEqualTo(IS_MONTH_START);

        Throwable beforeWorkMonth = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(
                "UPDATE payroll_credit SET payroll_month = DATE '2026-09-01' WHERE id = ?", credit.id())));
        assertThat(beforeWorkMonth).as("a month before the day was worked")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(beforeWorkMonth).getSQLState()).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(beforeWorkMonth).getConstraint()).isEqualTo(NOT_BEFORE_WORK_MONTH);

        Throwable noMonth = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(
                "UPDATE payroll_credit SET payroll_month = NULL WHERE id = ?", credit.id())));
        assertThat(noMonth).as("no month").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(noMonth).getSQLState()).isEqualTo(NOT_NULL_VIOLATION);
        assertThat(serverError(noMonth).getColumn()).isEqualTo("payroll_month");

        assertThatCode(() -> inRolledBackTransaction(() -> assertThat(jdbc.update(
                "UPDATE payroll_credit SET payroll_month = DATE '2026-11-01' WHERE id = ?", credit.id())).isOne()))
                .as("a later month").doesNotThrowAnyException();

        assertThat(jdbc.queryForObject("SELECT payroll_month FROM payroll_credit WHERE id = ?", LocalDate.class,
                credit.id())).as("every change was rolled back").isEqualTo(OCT_1);
    }

    /**
     * The pay slip reads one worker's payroll month, oldest work date first; the month close, salary sheet and ECR /
     * ESIC file read one company's payroll month, by the index V82 (step 1i) put in place of V79's
     * {@code idx_payroll_credit_company_payroll_month}: the same two columns the other way round, so one month's
     * companies are read by it too. The earning calendar (worker, work date), the admin credit list (company, work
     * date) and the one-credit-per-assignment-day-and-type index V79 keeps are still there; V83 (step 2a-1) made the
     * last one partial (corrections are left out, as a day may be corrected more than once) and added the plain
     * (assignment, date) index for the reads by assignment.
     */
    @Test
    void thePayrollMonthIndexesExist_andTheWorkDateIndexesAreKept() {
        assertThat(indexDefinition("idx_payroll_credit_worker_payroll_month")).singleElement().asString()
                .startsWith("CREATE INDEX ")
                .endsWith("payroll_credit USING btree (worker_id, payroll_month, credit_date)");
        assertThat(indexDefinition("idx_payroll_credit_payroll_month_company")).singleElement().asString()
                .startsWith("CREATE INDEX ").endsWith("payroll_credit USING btree (payroll_month, company_id)");
        assertThat(indexDefinition("idx_payroll_credit_company_payroll_month")).as("replaced by V82").isEmpty();

        assertThat(indexDefinition("idx_payroll_credit_worker_date")).singleElement().asString()
                .endsWith("(worker_id, credit_date)");
        assertThat(indexDefinition("idx_payroll_credit_company_date")).singleElement().asString()
                .endsWith("(company_id, credit_date)");
        assertThat(indexDefinition("uq_payroll_credit_app_date_type")).singleElement().asString()
                .startsWith("CREATE UNIQUE INDEX ")
                .contains("payroll_credit USING btree (vacancy_application_id, credit_date, credit_type) WHERE ")
                .contains("'CORRECTION'");
        assertThat(indexDefinition("idx_payroll_credit_app_date")).singleElement().asString()
                .startsWith("CREATE INDEX ")
                .endsWith("payroll_credit USING btree (vacancy_application_id, credit_date)");
    }

    // ============================================================================ attendance_pay_progress

    /**
     * One settled mark per assignment: the unique constraint the mark's upsert ({@code ON CONFLICT
     * (vacancy_application_id)}) relies on refuses a second row for the same assignment. The mark is a required date.
     */
    @Test
    void attendancePayProgressKeepsOneMarkPerAssignment() {
        assertThat(constraintDefinition("attendance_pay_progress", ONE_MARK_PER_ASSIGNMENT))
                .containsExactly("UNIQUE (vacancy_application_id)");
        Map<String, Object> settledThrough = column("attendance_pay_progress", "settled_through");
        assertThat(settledThrough.get("data_type")).isEqualTo("date");
        assertThat(settledThrough.get("is_nullable")).isEqualTo("NO");

        Assignment a = anAssignment();
        Throwable secondMark = catchThrowable(() -> inRolledBackTransaction(() -> {
            insertMark(a.applicationId(), OCT_1);
            insertMark(a.applicationId(), OCT_31);
        }));
        assertThat(secondMark).isInstanceOf(DuplicateKeyException.class);
        assertThat(serverError(secondMark).getConstraint()).isEqualTo(ONE_MARK_PER_ASSIGNMENT);
        assertThat(markCount(a.applicationId())).as("rolled back").isZero();
    }

    /**
     * The mark is derived progress, not financial history: its foreign key deletes it with its assignment ({@code ON
     * DELETE CASCADE}). Proven on an assignment with no attendance or credits (those keep theirs: ON DELETE RESTRICT),
     * inside a transaction that is rolled back, so the assignment is still there afterwards.
     */
    @Test
    void attendancePayProgressGoesWithItsAssignment() {
        assertThat(jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                        + "WHERE conrelid = 'attendance_pay_progress'::regclass AND contype = 'f'", String.class))
                .singleElement().asString()
                .startsWith("FOREIGN KEY (vacancy_application_id) REFERENCES vacancy_application(id)");
        assertThat(jdbc.queryForList("SELECT confdeltype FROM pg_constraint "
                        + "WHERE conrelid = 'attendance_pay_progress'::regclass AND contype = 'f' "
                        + "AND confrelid = 'vacancy_application'::regclass", String.class))
                .as("ON DELETE CASCADE").containsExactly("c");

        Assignment a = anAssignment();
        inRolledBackTransaction(() -> {
            insertMark(a.applicationId(), OCT_1);
            assertThat(markCount(a.applicationId())).isOne();
            assertThat(jdbc.update("DELETE FROM vacancy_application WHERE id = ?", a.applicationId())).isOne();
            assertThat(markCount(a.applicationId())).as("deleted with its assignment").isZero();
        });

        assertThat(jdbc.queryForObject("SELECT count(*) FROM vacancy_application WHERE id = ?", Integer.class,
                a.applicationId())).as("the assignment is back (rolled back)").isOne();
        assertThat(markCount(a.applicationId())).isZero();
    }

    // ============================================================================================= helpers

    /** A Daily assignment in October 2026 with nothing recorded yet. */
    private Assignment anAssignment() {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, null, false);
    }

    /** A worked 1 Oct credited by the real credit writer: one DAY credit paid in October (released at once). */
    private CreditRow aCreditOnOctober1() {
        Assignment a = anAssignment();
        UUID attendanceId = fx.present(a, OCT_1, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, OCT_1, attendanceId, SHIFT_START, SHIFT_END))).isEqualTo(1);
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).hasSize(1);
        return credits.get(0);
    }

    private void insertMark(UUID vacancyApplicationId, LocalDate settledThrough) {
        jdbc.update("INSERT INTO attendance_pay_progress (id, vacancy_application_id, settled_through) "
                + "VALUES (?, ?, ?)", UUID.randomUUID(), vacancyApplicationId, settledThrough);
    }

    private int markCount(UUID vacancyApplicationId) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM attendance_pay_progress "
                + "WHERE vacancy_application_id = ?", Integer.class, vacancyApplicationId);
        return count == null ? 0 : count;
    }

    /** The column's {@code data_type} and {@code is_nullable} in the application's schema. */
    private Map<String, Object> column(String table, String column) {
        return jdbc.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", table, column);
    }

    /** The table's constraint {@code name} as {@code pg_get_constraintdef} prints it; empty when it is missing. */
    private List<String> constraintDefinition(String table, String name) {
        return jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conrelid = ?::text::regclass AND conname = ?", String.class, table, name);
    }

    /** The definition of {@code payroll_credit}'s index {@code name} ({@code pg_indexes}); empty when it is missing. */
    private List<String> indexDefinition(String name) {
        return jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE schemaname = current_schema() "
                + "AND tablename = 'payroll_credit' AND indexname = ?", String.class, name);
    }

    /** Runs {@code work} in a new transaction that is rolled back at the end, whether it fails or not. */
    private void inRolledBackTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            work.run();
        });
    }

    /**
     * The PostgreSQL error behind {@code thrown}: its SQL state, column and constraint name, which (unlike the message
     * text) don't depend on the server's language.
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
