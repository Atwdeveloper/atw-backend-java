package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.domain.ExitKind;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.CompanyMonth;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.MonthOverviewRow;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.WorkerTotals;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitRelease;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitReleaseRepository;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The schema V82 ({@code V82__salary_money_pending_released.sql}, payroll redesign step 1i) leaves on the real
 * database, and the queries step 1i added on top of it, run against real rows:
 *
 * <ul>
 *   <li>{@code payroll_credit}: the money state (HELD, PENDING, RELEASED, FORFEITED; no default), the vacancy type it
 *       was paid under, its release time and kind, and the seven CHECKs that tie them together (plan §18 AJ-19, AR-1,
 *       AR-2); {@code payroll_month_close_id} is gone; the month index is reversed and a partial index finds PENDING
 *       credits.</li>
 *   <li>{@code payroll_exit_release}: one exit marker per Salary assignment (a unique key), ENDED or released through
 *       a vacancy end date (two CHECKs), going with its assignment.</li>
 *   <li>{@code payroll_month_close}: who released and who fully closed the month, only on a step that happened.</li>
 *   <li>The bulk releases ({@link PayrollCreditRepository#releasePendingOfMonth},
 *       {@link PayrollCreditRepository#releasePendingOfAssignment}), the reads that find what still waits, the month
 *       overview, the Pending / Released split of the salary sheet's totals and the count of released months.</li>
 * </ul>
 *
 * <p>Credits are made by the real credit writer ({@link PayrollCreditIngestionService#ingestDay}) from
 * {@link CreditTestFixture}'s October 2026 assignments: a Daily day starts RELEASED (AT_ONCE), a Salary day PENDING
 * (October isn't released and no exit marker exists: the nightly walk doesn't run in tests). Where a test needs a
 * credit in another payroll month or state it moves it with plain SQL, within the rules. A row that breaks a rule is
 * written inside a transaction that is always rolled back. V82's data mapping ran once, when the migration was applied,
 * and can't be replayed here.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SalaryMoneyMigrationIntegrationTest {

    private static final String STATUS = "chk_payroll_credit_status";
    private static final String VACANCY_TYPE = "chk_payroll_credit_vacancy_type";
    private static final String DAY_TYPE_FITS = "chk_payroll_credit_day_type_fits_vacancy_type";
    private static final String RELEASE_KIND = "chk_payroll_credit_release_kind";
    private static final String RELEASE_CONSISTENCY = "chk_payroll_credit_release_consistency";
    private static final String PENDING_IS_SALARY = "chk_payroll_credit_pending_is_salary";
    private static final String RELEASE_KIND_FITS = "chk_payroll_credit_release_kind_fits_vacancy_type";
    private static final String ONE_MARKER = "uq_payroll_exit_release_vacancy_application";
    private static final String EXIT_KIND = "chk_payroll_exit_release_kind";
    private static final String EXIT_THROUGH = "chk_payroll_exit_release_through";
    private static final String CLOSED_BY = "chk_payroll_month_close_closed_by";
    /** PostgreSQL's SQL states for a broken CHECK and a NOT NULL column. */
    private static final String CHECK_VIOLATION = "23514";
    private static final String NOT_NULL_VIOLATION = "23502";

    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final LocalDate OCT_7 = LocalDate.of(2026, 10, 7);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate JAN_1 = LocalDate.of(2027, 1, 1);
    /** Payroll months no other test uses, so the month-wide reads see only this class's rows. */
    private static final LocalDate OVERVIEW_MONTH = LocalDate.of(2031, 6, 1);
    private static final LocalDate COUNT_MONTH = LocalDate.of(2031, 2, 1);
    private static final LocalDate ENTITY_MONTH = LocalDate.of(2031, 3, 1);
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    /** Release and close times (microsecond precision, as PostgreSQL keeps them). */
    private static final Instant RELEASED_AT = Instant.parse("2026-12-02T20:00:00.123456Z");
    private static final Instant LATER = Instant.parse("2026-12-05T06:30:00.654321Z");
    private static final Instant EARNINGS_CLOSED_AT = Instant.parse("2026-12-01T20:00:00Z");
    private static final Instant FULLY_CLOSED_AT = Instant.parse("2026-12-03T10:00:00Z");
    private static final List<PayrollCreditStatus> PAYABLE =
            List.of(PayrollCreditStatus.PENDING, PayrollCreditStatus.RELEASED);

    private static final String SELECT_MONEY = "SELECT id, company_id, worker_id, credit_date, payroll_month, "
            + "vacancy_type, status, release_kind, released_at, updated_at, updated_by, version, net_amount "
            + "FROM payroll_credit ";
    private static final RowMapper<Money> MONEY = (rs, rowNum) -> new Money(rs.getObject("id", UUID.class),
            rs.getObject("company_id", UUID.class), rs.getObject("worker_id", UUID.class),
            rs.getObject("credit_date", LocalDate.class), rs.getObject("payroll_month", LocalDate.class),
            rs.getString("vacancy_type"), rs.getString("status"), rs.getString("release_kind"),
            instant(rs.getObject("released_at", OffsetDateTime.class)),
            instant(rs.getObject("updated_at", OffsetDateTime.class)), rs.getString("updated_by"),
            rs.getLong("version"), rs.getBigDecimal("net_amount"));
    private static final String INSERT_MARKER = "INSERT INTO payroll_exit_release (id, vacancy_application_id, "
            + "exit_kind, released_through) VALUES (?, ?, ?, ?)";
    private static final String INSERT_CLOSE = "INSERT INTO payroll_month_close (id, company_id, period_month, state, "
            + "earnings_closed_at, earnings_closed_by_admin_id, fully_closed_at, fully_closed_by_admin_id, created_by, "
            + "updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'test', 'test')";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollCreditRepository credits;
    @Autowired
    private PayrollExitReleaseRepository exitReleases;
    @Autowired
    private PayrollMonthCloseRepository monthCloses;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private CreditTestFixture fx;

    /** One saved credit's money state, read back with plain SQL. */
    private record Money(UUID id, UUID companyId, UUID workerId, LocalDate creditDate, LocalDate payrollMonth,
                         String vacancyType, String status, String releaseKind, Instant releasedAt, Instant updatedAt,
                         String updatedBy, long version, BigDecimal net) {
    }

    /** A (company, payroll month) pair as the queries return it. */
    private record MonthOf(UUID companyId, LocalDate payrollMonth) {
    }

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

    // ============================================================================================= the catalog

    @Test
    void theCreditKeepsItsVacancyTypeAndReleaseTimeAndKind_andNoLongerTheCloseId() {
        Map<String, Object> vacancyType = column("payroll_credit", "vacancy_type");
        assertThat(vacancyType.get("data_type")).isEqualTo("character varying");
        assertThat(vacancyType.get("is_nullable")).isEqualTo("NO");
        Map<String, Object> releasedAt = column("payroll_credit", "released_at");
        assertThat(releasedAt.get("data_type")).isEqualTo("timestamp with time zone");
        assertThat(releasedAt.get("is_nullable")).isEqualTo("YES");
        Map<String, Object> releaseKind = column("payroll_credit", "release_kind");
        assertThat(releaseKind.get("data_type")).isEqualTo("character varying");
        assertThat(releaseKind.get("is_nullable")).isEqualTo("YES");
        Map<String, Object> status = column("payroll_credit", "status");
        assertThat(status.get("is_nullable")).isEqualTo("NO");
        assertThat(status.get("column_default")).as("no default: the application always sets the money state")
                .isNull();
        assertThat(columnCount("payroll_credit", "payroll_month_close_id")).as("dropped").isZero();
    }

    @Test
    void theMoneyStateRulesExist() {
        assertThat(constraintDefinition("payroll_credit", STATUS)).singleElement().asString()
                .startsWith("CHECK").contains("'HELD'", "'PENDING'", "'RELEASED'", "'FORFEITED'")
                .doesNotContain("'OPEN'", "EARNINGS_CLOSED", "PENDING_WALLET_CREDIT");
        for (String name : List.of(VACANCY_TYPE, DAY_TYPE_FITS, RELEASE_KIND, RELEASE_CONSISTENCY, PENDING_IS_SALARY,
                RELEASE_KIND_FITS)) {
            assertThat(constraintDefinition("payroll_credit", name)).as(name).singleElement().asString()
                    .startsWith("CHECK");
        }
    }

    /**
     * One payroll month's companies, and one company's month, are read by (payroll_month, company_id); the partial
     * index holds only the PENDING credits. The (company_id, payroll_month) index V79 made is gone.
     */
    @Test
    void theMonthIndexIsReversed_andAPartialIndexFindsThePendingCredits() {
        assertThat(indexDefinition("payroll_credit", "idx_payroll_credit_payroll_month_company")).singleElement()
                .asString().startsWith("CREATE INDEX ")
                .endsWith("payroll_credit USING btree (payroll_month, company_id)");
        assertThat(indexDefinition("payroll_credit", "idx_payroll_credit_pending")).singleElement().asString()
                .startsWith("CREATE INDEX ")
                .contains("payroll_credit USING btree (payroll_month, company_id) WHERE")
                .contains("'PENDING'");
        assertThat(indexDefinition("payroll_credit", "idx_payroll_credit_company_payroll_month")).as("replaced")
                .isEmpty();
    }

    @Test
    void theExitMarkerTableKeepsOneMarkPerAssignment_andGoesWithIt() {
        assertThat(constraintDefinition("payroll_exit_release", ONE_MARKER))
                .containsExactly("UNIQUE (vacancy_application_id)");
        assertThat(constraintDefinition("payroll_exit_release", EXIT_KIND)).singleElement().asString()
                .startsWith("CHECK");
        assertThat(constraintDefinition("payroll_exit_release", EXIT_THROUGH)).singleElement().asString()
                .startsWith("CHECK");
        assertThat(column("payroll_exit_release", "exit_kind").get("is_nullable")).isEqualTo("NO");
        Map<String, Object> releasedThrough = column("payroll_exit_release", "released_through");
        assertThat(releasedThrough.get("data_type")).isEqualTo("date");
        assertThat(releasedThrough.get("is_nullable")).isEqualTo("YES");
        assertThat(foreignKeyDeleteRules("payroll_exit_release", "vacancy_application")).as("ON DELETE CASCADE")
                .containsExactly("c");
    }

    @Test
    void theMonthCloseRecordsWhoReleasedAndWhoFullyClosed() {
        for (String name : List.of("earnings_closed_by_admin_id", "fully_closed_by_admin_id")) {
            Map<String, Object> actor = column("payroll_month_close", name);
            assertThat(actor.get("data_type")).as(name).isEqualTo("uuid");
            assertThat(actor.get("is_nullable")).as(name).isEqualTo("YES");
        }
        assertThat(foreignKeyDeleteRules("payroll_month_close", "admin_user")).as("both ON DELETE SET NULL")
                .containsExactly("n", "n");
        assertThat(constraintDefinition("payroll_month_close", CLOSED_BY)).singleElement().asString()
                .startsWith("CHECK");
    }

    @Test
    void thePermissionToReleaseAndCloseAMonthIsRelabelled() {
        assertThat(jdbc.queryForObject("SELECT label FROM admin_permission WHERE code = 'payroll.close_month'",
                String.class))
                .isEqualTo("Release a company's month (close its earnings) and fully close it; record challan details");
    }

    // ====================================================================================== the rules hold

    /**
     * Every money-state CHECK refuses the row it is about, each tried on a real credit with exactly that one rule
     * broken: the Daily credit starts RELEASED (AT_ONCE), the Salary credit PENDING. Every change is rolled back.
     */
    @Test
    void everyMoneyStateRuleRefusesTheRowItIsAbout() {
        Money daily = credited(daily(fx.company()), OCT_5);
        Money salary = credited(salary(fx.company()), OCT_5);
        assertThat(daily.vacancyType()).isEqualTo("DAILY");
        assertThat(daily.status()).isEqualTo("RELEASED");
        assertThat(daily.releaseKind()).isEqualTo("AT_ONCE");
        assertThat(daily.releasedAt()).isNotNull();
        assertThat(salary.vacancyType()).isEqualTo("SALARY");
        assertThat(salary.status()).isEqualTo("PENDING");
        assertThat(salary.releaseKind()).isNull();
        assertThat(salary.releasedAt()).isNull();

        for (String old : List.of("OPEN", "EARNINGS_CLOSED", "PENDING_WALLET_CREDIT")) {
            assertRefusedBy(STATUS, "UPDATE payroll_credit SET status = ?, release_kind = NULL, released_at = NULL "
                    + "WHERE id = ?", old, daily.id());
        }
        assertRefusedBy(PENDING_IS_SALARY, "UPDATE payroll_credit SET status = 'PENDING', release_kind = NULL, "
                + "released_at = NULL WHERE id = ?", daily.id());
        assertRefusedBy(RELEASE_CONSISTENCY, "UPDATE payroll_credit SET released_at = NULL WHERE id = ?", daily.id());
        assertRefusedBy(RELEASE_CONSISTENCY, "UPDATE payroll_credit SET release_kind = NULL WHERE id = ?", daily.id());
        assertRefusedBy(RELEASE_CONSISTENCY, "UPDATE payroll_credit SET released_at = now() WHERE id = ?",
                salary.id());
        assertRefusedBy(RELEASE_CONSISTENCY, "UPDATE payroll_credit SET release_kind = 'EXIT' WHERE id = ?",
                salary.id());
        assertRefusedBy(RELEASE_KIND_FITS, "UPDATE payroll_credit SET status = 'RELEASED', release_kind = 'AT_ONCE', "
                + "released_at = now() WHERE id = ?", salary.id());
        assertRefusedBy(RELEASE_KIND_FITS, "UPDATE payroll_credit SET release_kind = 'MONTH_RELEASE' WHERE id = ?",
                daily.id());
        assertRefusedBy(RELEASE_KIND_FITS, "UPDATE payroll_credit SET release_kind = 'EXIT' WHERE id = ?",
                daily.id());
        assertRefusedBy(RELEASE_KIND, "UPDATE payroll_credit SET status = 'RELEASED', release_kind = 'LATER', "
                + "released_at = now() WHERE id = ?", salary.id());
        assertRefusedBy(DAY_TYPE_FITS, "UPDATE payroll_credit SET credit_type = 'SALARY_DAY' WHERE id = ?",
                daily.id());
        assertRefusedBy(DAY_TYPE_FITS, "UPDATE payroll_credit SET credit_type = 'DAY' WHERE id = ?", salary.id());
        assertRefusedBy(VACANCY_TYPE, "UPDATE payroll_credit SET vacancy_type = 'WEEKLY' WHERE id = ?", daily.id());

        Throwable noVacancyType = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(
                "UPDATE payroll_credit SET vacancy_type = NULL WHERE id = ?", daily.id())));
        assertThat(noVacancyType).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(noVacancyType).getSQLState()).isEqualTo(NOT_NULL_VIOLATION);
        assertThat(serverError(noVacancyType).getColumn()).isEqualTo("vacancy_type");

        assertAllowed("Salary pay released at the exit", "UPDATE payroll_credit SET status = 'RELEASED', "
                + "release_kind = 'EXIT', released_at = now() WHERE id = ?", salary.id());
        assertAllowed("Salary pay released with its month", "UPDATE payroll_credit SET status = 'RELEASED', "
                + "release_kind = 'MONTH_RELEASE', released_at = now() WHERE id = ?", salary.id());
        assertAllowed("an unpaid trial's day", "UPDATE payroll_credit SET status = 'HELD', release_kind = NULL, "
                + "released_at = NULL WHERE id = ?", daily.id());
        assertAllowed("a failed trial's day", "UPDATE payroll_credit SET status = 'FORFEITED', release_kind = NULL, "
                + "released_at = NULL WHERE id = ?", salary.id());
        assertThat(money(daily.id())).as("every change was rolled back").isEqualTo(daily);
        assertThat(money(salary.id())).isEqualTo(salary);
    }

    /** The entity reads the new columns back as the credit writer stored them. */
    @Test
    void theCreditEntityReadsItsMoneyState() {
        Money daily = credited(daily(fx.company()), OCT_5);
        Money salary = credited(salary(fx.company()), OCT_5);

        PayrollCredit dailyCredit = credits.findById(daily.id()).orElseThrow();
        PayrollCredit salaryCredit = credits.findById(salary.id()).orElseThrow();

        assertThat(dailyCredit.getVacancyType()).isEqualTo(PayStructureType.DAILY);
        assertThat(dailyCredit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(dailyCredit.getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);
        assertThat(dailyCredit.getReleasedAt()).isEqualTo(daily.releasedAt());
        assertThat(salaryCredit.getVacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(salaryCredit.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(salaryCredit.getReleaseKind()).isNull();
        assertThat(salaryCredit.getReleasedAt()).isNull();
    }

    @Test
    void theExitMarkerRulesRefuseABadMarker() {
        Assignment a = salary(fx.company());

        assertRefusedBy(EXIT_THROUGH, INSERT_MARKER, UUID.randomUUID(), a.applicationId(), "ENDED", date(OCT_31));
        assertRefusedBy(EXIT_THROUGH, INSERT_MARKER, UUID.randomUUID(), a.applicationId(), "VACANCY_END_DATE",
                date(null));
        assertRefusedBy(EXIT_KIND, INSERT_MARKER, UUID.randomUUID(), a.applicationId(), "GONE", date(OCT_31));
        Throwable second = catchThrowable(() -> inRolledBackTransaction(() -> {
            insertMarker(a.applicationId(), "ENDED", null);
            insertMarker(a.applicationId(), "VACANCY_END_DATE", OCT_31);
        }));
        assertThat(second).isInstanceOf(DuplicateKeyException.class);
        assertThat(serverError(second).getConstraint()).isEqualTo(ONE_MARKER);

        assertThatCode(() -> inRolledBackTransaction(() -> insertMarker(a.applicationId(), "ENDED", null)))
                .as("ended: every day").doesNotThrowAnyException();
        assertThatCode(() -> inRolledBackTransaction(() -> insertMarker(a.applicationId(), "VACANCY_END_DATE",
                OCT_31))).as("through the vacancy end date").doesNotThrowAnyException();
        assertThat(markerCount(a.applicationId())).as("rolled back").isZero();
    }

    /**
     * A marker is state derived from its assignment, not money history (that stays on the credits): it goes with its
     * assignment. Proven on an assignment with no attendance or credits, in a transaction that is rolled back.
     */
    @Test
    void anExitMarkerGoesWithItsAssignment() {
        Assignment a = salary(fx.company());

        inRolledBackTransaction(() -> {
            insertMarker(a.applicationId(), "ENDED", null);
            assertThat(markerCount(a.applicationId())).isOne();
            assertThat(jdbc.update("DELETE FROM vacancy_application WHERE id = ?", a.applicationId())).isOne();
            assertThat(markerCount(a.applicationId())).as("deleted with its assignment").isZero();
        });

        assertThat(jdbc.queryForObject("SELECT count(*) FROM vacancy_application WHERE id = ?", Integer.class,
                a.applicationId())).as("the assignment is back (rolled back)").isOne();
    }

    /** The entity and its repository: saved, found by its assignment, widened from a date to ENDED. */
    @Test
    void anExitMarkerIsSavedFoundAndWidened() {
        Assignment a = salary(fx.company());
        PayrollExitRelease saved = exitReleases.save(PayrollExitRelease.of(a.applicationId(), OCT_31));

        PayrollExitRelease found = exitReleases.findByVacancyApplicationId(a.applicationId()).orElseThrow();
        assertThat(found.getId()).isEqualTo(saved.getId());
        assertThat(found.getExitKind()).isEqualTo(ExitKind.VACANCY_END_DATE);
        assertThat(found.getReleasedThrough()).isEqualTo(OCT_31);
        assertThat(markerColumn(a.applicationId(), "exit_kind", String.class)).isEqualTo("VACANCY_END_DATE");
        assertThat(markerColumn(a.applicationId(), "released_through", LocalDate.class)).isEqualTo(OCT_31);

        found.widenTo(null);
        exitReleases.save(found);

        assertThat(markerColumn(a.applicationId(), "exit_kind", String.class)).isEqualTo("ENDED");
        assertThat(markerColumn(a.applicationId(), "released_through", LocalDate.class)).isNull();
        assertThat(exitReleases.findByVacancyApplicationId(UUID.randomUUID())).isEmpty();
    }

    @Test
    void anActorIsOnlyRecordedOnAStepThatHappened() {
        UUID company = fx.company().id();
        UUID admin = fx.adminId();

        assertRefusedBy(CLOSED_BY, INSERT_CLOSE, UUID.randomUUID(), company, ENTITY_MONTH, "OPEN", timestamp(null),
                uuid(admin), timestamp(null), uuid(null));
        assertRefusedBy(CLOSED_BY, INSERT_CLOSE, UUID.randomUUID(), company, ENTITY_MONTH, "EARNINGS_CLOSED",
                timestamp(EARNINGS_CLOSED_AT), uuid(null), timestamp(null), uuid(admin));

        assertAllowed("released by an admin", INSERT_CLOSE, UUID.randomUUID(), company, ENTITY_MONTH,
                "EARNINGS_CLOSED", timestamp(EARNINGS_CLOSED_AT), uuid(admin), timestamp(null), uuid(null));
        assertAllowed("released by the system", INSERT_CLOSE, UUID.randomUUID(), company, ENTITY_MONTH,
                "EARNINGS_CLOSED", timestamp(EARNINGS_CLOSED_AT), uuid(null), timestamp(null), uuid(null));
        assertAllowed("released and fully closed", INSERT_CLOSE, UUID.randomUUID(), company, ENTITY_MONTH,
                "FULLY_CLOSED", timestamp(EARNINGS_CLOSED_AT), uuid(null), timestamp(FULLY_CLOSED_AT), uuid(admin));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payroll_month_close WHERE company_id = ? "
                + "AND period_month = ?", Integer.class, company, ENTITY_MONTH)).as("rolled back").isZero();
    }

    /** The entity records who released and who fully closed the month; empty = the system. */
    @Test
    void closeEarningsAndCloseFullyRecordWhoDidIt() {
        UUID admin = fx.adminId();
        PayrollMonthClose byAdmin = monthCloses.save(new PayrollMonthClose(fx.company().id(),
                YearMonth.from(ENTITY_MONTH)));

        byAdmin.closeEarnings(EARNINGS_CLOSED_AT, admin);
        byAdmin = monthCloses.save(byAdmin);

        Map<String, Object> released = closeRow(byAdmin.getId());
        assertThat(released.get("state")).isEqualTo("EARNINGS_CLOSED");
        assertThat(released.get("earnings_closed_by_admin_id")).isEqualTo(admin);
        assertThat(released.get("fully_closed_by_admin_id")).isNull();

        byAdmin.closeFully(FULLY_CLOSED_AT, admin);
        byAdmin = monthCloses.save(byAdmin);

        Map<String, Object> closed = closeRow(byAdmin.getId());
        assertThat(closed.get("state")).isEqualTo("FULLY_CLOSED");
        assertThat(closed.get("earnings_closed_by_admin_id")).isEqualTo(admin);
        assertThat(closed.get("fully_closed_by_admin_id")).isEqualTo(admin);
        assertThat(byAdmin.getEarningsClosedByAdminId()).isEqualTo(admin);
        assertThat(byAdmin.getFullyClosedByAdminId()).isEqualTo(admin);

        PayrollMonthClose bySystem = monthCloses.save(new PayrollMonthClose(fx.newCompany().id(),
                YearMonth.from(ENTITY_MONTH)));
        bySystem.closeEarnings(EARNINGS_CLOSED_AT, null);
        bySystem = monthCloses.save(bySystem);

        Map<String, Object> releasedBySystem = closeRow(bySystem.getId());
        assertThat(releasedBySystem.get("state")).isEqualTo("EARNINGS_CLOSED");
        assertThat(releasedBySystem.get("earnings_closed_by_admin_id")).as("the system").isNull();
    }

    // ============================================================================================ the releases

    /**
     * A month's release: ONE statement releases every PENDING credit of that company paid in that month (MONTH_RELEASE,
     * at the given time, by the given auditor, the version moved on), and nothing else: not a credit of the same
     * assignment paid in November, not another company's, not a Daily credit (already released). A second release
     * finds nothing, and the first release time stays.
     */
    @Test
    void releasePendingOfMonth_releasesOnlyThatCompanysPendingCreditsOfThatMonth() {
        Company company = fx.company();
        Assignment s = salary(company);
        Money oct5 = credited(s, OCT_5);
        Money oct6 = credited(s, OCT_6);
        Money oct7 = credited(s, OCT_7);
        moveToMonth(oct7, NOV_1);
        Money otherCompany = credited(salary(fx.newCompany()), OCT_5);
        Money daily = credited(daily(company), OCT_5);
        assertThat(List.of(oct5, oct6, oct7, otherCompany)).extracting(Money::status).containsOnly("PENDING");

        assertThat(credits.releasePendingOfMonth(company.id(), OCT_1, RELEASED_AT, "admin-1")).isEqualTo(2);

        for (Money before : List.of(oct5, oct6)) {
            Money after = money(before.id());
            assertThat(after.status()).isEqualTo("RELEASED");
            assertThat(after.releaseKind()).isEqualTo("MONTH_RELEASE");
            assertThat(after.releasedAt()).isEqualTo(RELEASED_AT);
            assertThat(after.updatedAt()).isEqualTo(RELEASED_AT);
            assertThat(after.updatedBy()).isEqualTo("admin-1");
            assertThat(after.version()).as("the version moves on").isEqualTo(before.version() + 1);
            assertThat(after.payrollMonth()).isEqualTo(OCT_1);
        }
        Money november = money(oct7.id());
        assertThat(november.status()).as("paid in November").isEqualTo("PENDING");
        assertThat(november.version()).isEqualTo(oct7.version());
        assertThat(money(otherCompany.id())).as("another company's").isEqualTo(otherCompany);
        assertThat(money(daily.id())).as("already released").isEqualTo(daily);

        assertThat(credits.releasePendingOfMonth(company.id(), OCT_1, LATER, "system")).as("nothing left").isZero();
        assertThat(money(oct5.id()).releasedAt()).as("keeps its first release").isEqualTo(RELEASED_AT);
    }

    /**
     * An exit release: it finds the (company, month) pairs of the assignment's PENDING credits up to its date (every
     * day without one), oldest month first, and ONE statement releases them (EXIT) in their own payroll months. Other
     * assignments' credits are untouched; a repeat finds and releases nothing.
     */
    @Test
    void anExitReleaseFindsAndReleasesThePendingDaysUpToItsDate_orEveryDay() {
        Company company = fx.company();
        Assignment s = salary(company);
        Money oct5 = credited(s, OCT_5);
        Money oct6 = credited(s, OCT_6);
        Money oct7 = credited(s, OCT_7);
        moveToMonth(oct7, NOV_1);
        Money otherAssignment = credited(salary(company), OCT_5);
        Money daily = credited(daily(company), OCT_6);

        assertThat(months(credits.findPendingMonthsOfAssignment(s.applicationId(), OCT_6)))
                .containsExactly(new MonthOf(company.id(), OCT_1));
        assertThat(months(credits.findPendingMonthsOfAssignment(s.applicationId(), null)))
                .containsExactly(new MonthOf(company.id(), OCT_1), new MonthOf(company.id(), NOV_1));

        assertThat(credits.releasePendingOfAssignment(s.applicationId(), OCT_6, RELEASED_AT, "system")).isEqualTo(2);

        for (Money before : List.of(oct5, oct6)) {
            Money after = money(before.id());
            assertThat(after.status()).isEqualTo("RELEASED");
            assertThat(after.releaseKind()).isEqualTo("EXIT");
            assertThat(after.releasedAt()).isEqualTo(RELEASED_AT);
            assertThat(after.updatedAt()).isEqualTo(RELEASED_AT);
            assertThat(after.updatedBy()).isEqualTo("system");
            assertThat(after.version()).isEqualTo(before.version() + 1);
            assertThat(after.payrollMonth()).isEqualTo(OCT_1);
        }
        assertThat(money(oct7.id()).status()).as("after the date").isEqualTo("PENDING");
        assertThat(credits.findPendingMonthsOfAssignment(s.applicationId(), OCT_6)).isEmpty();
        assertThat(months(credits.findPendingMonthsOfAssignment(s.applicationId(), null)))
                .containsExactly(new MonthOf(company.id(), NOV_1));

        assertThat(credits.releasePendingOfAssignment(s.applicationId(), null, LATER, "system")).isOne();

        Money november = money(oct7.id());
        assertThat(november.status()).isEqualTo("RELEASED");
        assertThat(november.releaseKind()).isEqualTo("EXIT");
        assertThat(november.releasedAt()).isEqualTo(LATER);
        assertThat(november.payrollMonth()).as("stays in its payroll month").isEqualTo(NOV_1);
        assertThat(credits.releasePendingOfAssignment(s.applicationId(), null, LATER, "system")).isZero();
        assertThat(credits.findPendingMonthsOfAssignment(s.applicationId(), null)).isEmpty();
        assertThat(money(otherAssignment.id())).as("another assignment's").isEqualTo(otherAssignment);
        assertThat(money(daily.id())).isEqualTo(daily);
    }

    // ============================================================================================ the finders

    /**
     * What the nightly release picks when December has just ended, and which companies "Release last month" for
     * everyone releases:
     * <ul>
     *   <li>A: PENDING in October (a missed month), PENDING in December although December is released (a stray),
     *       PENDING in January (after the month just ended);</li>
     *   <li>B: PENDING in December, no close row;</li>
     *   <li>C: only a HELD credit in December, whose close row is still OPEN (released even with nothing Pending);</li>
     *   <li>D: a RELEASED credit in released December and one in October: nothing to do.</li>
     * </ul>
     * Other tests' leftover rows may show up in the month-wide reads, so the checks keep to this test's companies; the
     * order is checked over everything.
     */
    @Test
    void theReleaseFindersPickMonthsStillPending_andUnreleasedMonths() {
        Company a = fx.company();
        Company b = fx.newCompany();
        Company c = fx.newCompany();
        Company d = fx.newCompany();
        Assignment sa = salary(a);
        credited(sa, OCT_5);
        moveToMonth(credited(sa, OCT_6), DEC_1);
        moveToMonth(credited(sa, OCT_7), JAN_1);
        moveToMonth(credited(salary(b), OCT_5), DEC_1);
        Money held = credited(daily(c), OCT_5);
        moveToMonth(held, DEC_1);
        makeHeld(held);
        Assignment dd = daily(d);
        moveToMonth(credited(dd, OCT_5), DEC_1);
        credited(dd, OCT_6);
        insertClose(a.id(), DEC_1, "EARNINGS_CLOSED", null);
        insertClose(c.id(), DEC_1, "OPEN", null);
        insertClose(d.id(), DEC_1, "EARNINGS_CLOSED", fx.adminId());
        Set<UUID> mine = Set.of(a.id(), b.id(), c.id(), d.id());

        List<MonthOf> dueAfterDecember = months(credits.findCompanyMonthsDueForRelease(DEC_1));
        List<MonthOf> expected = new ArrayList<>();
        expected.add(new MonthOf(a.id(), OCT_1));
        sortedByText(a.id(), b.id(), c.id()).forEach(id -> expected.add(new MonthOf(id, DEC_1)));
        assertThat(dueAfterDecember.stream().filter(m -> mine.contains(m.companyId())).toList())
                .containsExactlyElementsOf(expected);
        assertThat(dueAfterDecember).doesNotHaveDuplicates()
                .isSortedAccordingTo(Comparator.comparing(MonthOf::payrollMonth)
                        .thenComparing(m -> m.companyId().toString()));
        assertThat(months(credits.findCompanyMonthsDueForRelease(NOV_1)).stream()
                .filter(m -> mine.contains(m.companyId())).toList())
                .as("only months up to the one just ended").containsExactly(new MonthOf(a.id(), OCT_1));

        List<UUID> unreleasedDecember = credits.findCompaniesWithUnreleasedMonth(DEC_1);
        assertThat(unreleasedDecember.stream().filter(mine::contains).toList())
                .containsExactlyElementsOf(sortedByText(b.id(), c.id()));
        assertThat(unreleasedDecember).doesNotHaveDuplicates()
                .isSortedAccordingTo(Comparator.comparing(UUID::toString));
        assertThat(credits.findCompaniesWithUnreleasedMonth(OCT_1).stream().filter(mine::contains).toList())
                .containsExactlyElementsOf(sortedByText(a.id(), d.id()));
        assertThat(credits.findCompaniesWithUnreleasedMonth(JAN_1).stream().filter(mine::contains).toList())
                .containsExactly(a.id());
    }

    /**
     * The month overview, with amounts set so the rounding rule shows: each worker's month total is rounded UP to the
     * paisa the salary-sheet way (to 3 decimals half up first, {@code PayrollReportService.roundUpAtMonthEnd}), then
     * the company's workers are added up. A: two Salary workers with 1000.001 Pending each (2000.02, not 2000.01 from
     * rounding the company's total nor 2000.04 from rounding each credit), the first also with 100.0001 Released
     * (100.00, as on the salary sheet: 100.000 at 3 decimals is already a whole paisa); B: 300.0049 Pending (300.005 at
     * 3 decimals, so 300.01) and a held day (left out), an OPEN close row; C: a Daily worker with two 400.0004 Released
     * days (800.01, not 800.02), its month released by an admin. Most Pending first; filtered by state; paged with its
     * count.
     */
    @Test
    void theMonthOverviewAddsUpEachWorkersRoundedNet_filtersByState_andPages() {
        Company a = fx.company();
        Company b = fx.newCompany();
        Company c = fx.newCompany();
        Assignment a1 = salary(a);
        for (Assignment s : List.of(a1, salary(a))) {
            for (LocalDate day : List.of(OCT_5, OCT_6)) {
                Money pending = credited(s, day);
                moveToMonth(pending, OVERVIEW_MONTH);
                setNet(pending, "500.0005");
            }
        }
        Money aReleased = credited(a1, OCT_7);
        moveToMonth(aReleased, OVERVIEW_MONTH);
        setNet(aReleased, "100.0001");
        releaseWithItsMonth(aReleased);
        Assignment b1 = salary(b);
        Money bPending = credited(b1, OCT_5);
        moveToMonth(bPending, OVERVIEW_MONTH);
        setNet(bPending, "300.0049");
        Money bHeld = credited(b1, OCT_6);
        moveToMonth(bHeld, OVERVIEW_MONTH);
        makeHeld(bHeld);
        Assignment c1 = daily(c);
        for (LocalDate day : List.of(OCT_5, OCT_6)) {
            Money released = credited(c1, day);
            moveToMonth(released, OVERVIEW_MONTH);
            setNet(released, "400.0004");
        }
        insertClose(b.id(), OVERVIEW_MONTH, "OPEN", null);
        insertClose(c.id(), OVERVIEW_MONTH, "EARNINGS_CLOSED", fx.adminId());

        Page<MonthOverviewRow> all = credits.findMonthOverview(OVERVIEW_MONTH, null, PageRequest.of(0, 10));

        assertThat(all.getTotalElements()).isEqualTo(3);
        assertThat(all.getContent()).extracting(MonthOverviewRow::getCompanyId)
                .as("most Pending first").containsExactly(a.id(), b.id(), c.id());
        MonthOverviewRow rowA = all.getContent().get(0);
        assertThat(rowA.getState()).as("no close row").isEqualTo("OPEN");
        assertThat(rowA.getEarningsClosedAt()).isNull();
        assertThat(rowA.getEarningsClosedByAdminId()).isNull();
        assertThat(rowA.getFullyClosedAt()).isNull();
        assertThat(rowA.getPendingNet()).isEqualTo(new BigDecimal("2000.02"));
        assertThat(rowA.getReleasedNet()).as("100.0001 rounds to 100.000 first, as on the salary sheet")
                .isEqualTo(new BigDecimal("100.00"));
        assertThat(rowA.getPendingCredits()).isEqualTo(4L);
        MonthOverviewRow rowB = all.getContent().get(1);
        assertThat(rowB.getState()).as("an OPEN close row").isEqualTo("OPEN");
        assertThat(rowB.getPendingNet()).isEqualTo(new BigDecimal("300.01"));
        assertThat(rowB.getReleasedNet()).isEqualTo(new BigDecimal("0.00"));
        assertThat(rowB.getPendingCredits()).as("the held day is left out").isEqualTo(1L);
        MonthOverviewRow rowC = all.getContent().get(2);
        assertThat(rowC.getState()).isEqualTo("EARNINGS_CLOSED");
        assertThat(rowC.getEarningsClosedAt()).isEqualTo(EARNINGS_CLOSED_AT);
        assertThat(rowC.getEarningsClosedByAdminId()).isEqualTo(fx.adminId());
        assertThat(rowC.getFullyClosedAt()).isNull();
        assertThat(rowC.getPendingNet()).isEqualTo(new BigDecimal("0.00"));
        assertThat(rowC.getReleasedNet()).as("one worker's 800.0008, rounded up once")
                .isEqualTo(new BigDecimal("800.01"));
        assertThat(rowC.getPendingCredits()).isZero();

        // A full first page makes Spring Data run the count query; the second page holds the rest.
        Page<MonthOverviewRow> first = credits.findMonthOverview(OVERVIEW_MONTH, null, PageRequest.of(0, 2));
        assertThat(first.getContent()).extracting(MonthOverviewRow::getCompanyId).containsExactly(a.id(), b.id());
        assertThat(first.getTotalElements()).isEqualTo(3);
        assertThat(first.getTotalPages()).isEqualTo(2);
        Page<MonthOverviewRow> second = credits.findMonthOverview(OVERVIEW_MONTH, null, PageRequest.of(1, 2));
        assertThat(second.getContent()).extracting(MonthOverviewRow::getCompanyId).containsExactly(c.id());
        assertThat(second.getTotalElements()).isEqualTo(3);

        Page<MonthOverviewRow> open = credits.findMonthOverview(OVERVIEW_MONTH, "OPEN", PageRequest.of(0, 2));
        assertThat(open.getContent()).extracting(MonthOverviewRow::getCompanyId)
                .as("no close row, or an OPEN one").containsExactly(a.id(), b.id());
        assertThat(open.getTotalElements()).isEqualTo(2);
        Page<MonthOverviewRow> released = credits.findMonthOverview(OVERVIEW_MONTH, "EARNINGS_CLOSED",
                PageRequest.of(0, 1));
        assertThat(released.getContent()).extracting(MonthOverviewRow::getCompanyId).containsExactly(c.id());
        assertThat(released.getTotalElements()).isOne();
        Page<MonthOverviewRow> fullyClosed = credits.findMonthOverview(OVERVIEW_MONTH, "FULLY_CLOSED",
                PageRequest.of(0, 1));
        assertThat(fullyClosed.getContent()).isEmpty();
        assertThat(fullyClosed.getTotalElements()).isZero();
    }

    /**
     * The salary sheet's per-worker totals split the net by money state: 5 Oct released at the exit, 6 Oct still
     * Pending, 7 Oct held (not payable, so not summed at all); a Daily worker's net is all Released.
     */
    @Test
    void sumByWorkerSplitsEachWorkersNetIntoPendingAndReleased() {
        Company company = fx.company();
        Assignment s = salary(company);
        Money oct5 = credited(s, OCT_5);
        Money oct6 = credited(s, OCT_6);
        makeHeld(credited(s, OCT_7));
        assertThat(credits.releasePendingOfAssignment(s.applicationId(), OCT_5, RELEASED_AT, "system")).isOne();
        Assignment d = daily(company);
        Money daily = credited(d, OCT_5);

        Map<UUID, WorkerTotals> totals = credits.sumByWorker(company.id(), OCT_1, PAYABLE).stream()
                .collect(Collectors.toMap(WorkerTotals::getWorkerId, Function.identity()));

        assertThat(totals).containsOnlyKeys(s.workerId(), d.workerId());
        WorkerTotals salaried = totals.get(s.workerId());
        assertThat(salaried.getCreditDays()).as("the held day isn't payable").isEqualTo(2L);
        assertThat(salaried.getNet()).isEqualByComparingTo(oct5.net().add(oct6.net()));
        assertThat(salaried.getReleasedNet()).as("5 Oct").isEqualByComparingTo(oct5.net());
        assertThat(salaried.getPendingNet()).as("6 Oct").isEqualByComparingTo(oct6.net());
        assertThat(salaried.getPendingCredits()).isEqualTo(1L);
        WorkerTotals dailyWorker = totals.get(d.workerId());
        assertThat(dailyWorker.getNet()).isEqualByComparingTo(daily.net());
        assertThat(dailyWorker.getReleasedNet()).isEqualByComparingTo(daily.net());
        assertThat(dailyWorker.getPendingNet()).isEqualByComparingTo("0");
        assertThat(dailyWorker.getPendingCredits()).isZero();
    }

    @Test
    void countReleasedInMonthCountsTheReleasedAndFullyClosedMonths() {
        long before = monthCloses.countReleasedInMonth(COUNT_MONTH);
        UUID company = fx.company().id();
        insertClose(company, COUNT_MONTH, "OPEN", null);
        insertClose(company, COUNT_MONTH.plusMonths(1), "EARNINGS_CLOSED", null);
        insertClose(fx.newCompany().id(), COUNT_MONTH, "EARNINGS_CLOSED", null);
        insertClose(fx.newCompany().id(), COUNT_MONTH, "FULLY_CLOSED", fx.adminId());

        assertThat(monthCloses.countReleasedInMonth(COUNT_MONTH) - before)
                .as("released and fully closed; not the OPEN row, not the next month").isEqualTo(2);
    }

    // ============================================================================================= helpers

    private Assignment salary(Company company) {
        return fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31, false, null,
                null, false);
    }

    private Assignment daily(Company company) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null, null,
                false);
    }

    /** Credits a worked {@code day} (09:00-18:00) with the real credit writer and returns its one credit. */
    private Money credited(Assignment a, LocalDate day) {
        UUID attendanceId = fx.present(a, day, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, day, attendanceId, SHIFT_START, SHIFT_END)))
                .as("credits made for %s", day).isEqualTo(1);
        List<Money> made = jdbc.query(SELECT_MONEY + "WHERE vacancy_application_id = ? AND credit_date = ?", MONEY,
                a.applicationId(), day);
        assertThat(made).hasSize(1);
        return made.get(0);
    }

    private Money money(UUID creditId) {
        return jdbc.queryForObject(SELECT_MONEY + "WHERE id = ?", MONEY, creditId);
    }

    /** Moves the credit to a later payroll month (as if its work month had been fully closed when it was made). */
    private void moveToMonth(Money credit, LocalDate payrollMonth) {
        assertThat(jdbc.update("UPDATE payroll_credit SET payroll_month = ? WHERE id = ?", payrollMonth, credit.id()))
                .isOne();
    }

    /** Makes the credit an unpaid trial's day. */
    private void makeHeld(Money credit) {
        assertThat(jdbc.update("UPDATE payroll_credit SET status = 'HELD', release_kind = NULL, released_at = NULL "
                + "WHERE id = ?", credit.id())).isOne();
    }

    /** Releases one Salary credit with its month. */
    private void releaseWithItsMonth(Money credit) {
        assertThat(jdbc.update("UPDATE payroll_credit SET status = 'RELEASED', release_kind = 'MONTH_RELEASE', "
                + "released_at = ? WHERE id = ?", RELEASED_AT.atOffset(ZoneOffset.UTC), credit.id())).isOne();
    }

    /** Gives the credit this net (and gross), with nothing taken off, so the net still adds up. */
    private void setNet(Money credit, String net) {
        BigDecimal amount = new BigDecimal(net);
        assertThat(jdbc.update("UPDATE payroll_credit SET gross_amount = ?, worker_statutory_total = 0, "
                + "fund_total = 0, total_deductions_applied = 0, net_amount = ? WHERE id = ?", amount, amount,
                credit.id())).isOne();
    }

    /** A close row in {@code state} (its times filled in to match); {@code releasedBy} = who released it. */
    private void insertClose(UUID companyId, LocalDate month, String state, UUID releasedBy) {
        jdbc.update(INSERT_CLOSE, UUID.randomUUID(), companyId, month, state,
                timestamp(state.equals("OPEN") ? null : EARNINGS_CLOSED_AT), uuid(releasedBy),
                timestamp(state.equals("FULLY_CLOSED") ? FULLY_CLOSED_AT : null), uuid(null));
    }

    private Map<String, Object> closeRow(UUID id) {
        return jdbc.queryForMap("SELECT state, earnings_closed_by_admin_id, fully_closed_by_admin_id "
                + "FROM payroll_month_close WHERE id = ?", id);
    }

    private void insertMarker(UUID vacancyApplicationId, String exitKind, LocalDate releasedThrough) {
        jdbc.update(INSERT_MARKER, UUID.randomUUID(), vacancyApplicationId, exitKind, date(releasedThrough));
    }

    private int markerCount(UUID vacancyApplicationId) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_exit_release "
                + "WHERE vacancy_application_id = ?", Integer.class, vacancyApplicationId);
        return count == null ? 0 : count;
    }

    private <T> T markerColumn(UUID vacancyApplicationId, String column, Class<T> type) {
        return jdbc.queryForObject("SELECT " + column + " FROM payroll_exit_release WHERE vacancy_application_id = ?",
                type, vacancyApplicationId);
    }

    private static List<MonthOf> months(List<CompanyMonth> rows) {
        return rows.stream().map(m -> new MonthOf(m.getCompanyId(), m.getPayrollMonth())).toList();
    }

    /** The ids in PostgreSQL's uuid order (byte order, which is the order of their text). */
    private static List<UUID> sortedByText(UUID... ids) {
        return Stream.of(ids).sorted(Comparator.comparing(UUID::toString)).toList();
    }

    private static SqlParameterValue date(LocalDate value) {
        return new SqlParameterValue(Types.DATE, value);
    }

    private static SqlParameterValue timestamp(Instant value) {
        return new SqlParameterValue(Types.TIMESTAMP_WITH_TIMEZONE,
                value == null ? null : value.atOffset(ZoneOffset.UTC));
    }

    private static SqlParameterValue uuid(UUID value) {
        return new SqlParameterValue(Types.OTHER, value);
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    /** Asserts that {@code sql} (rolled back) breaks exactly the CHECK {@code constraint}. */
    private void assertRefusedBy(String constraint, String sql, Object... args) {
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(sql, args)));
        assertThat(thrown).as(constraint).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(constraint).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).isEqualTo(constraint);
    }

    /** Asserts that {@code sql} (rolled back) changes one row without breaking a rule. */
    private void assertAllowed(String what, String sql, Object... args) {
        assertThatCode(() -> inRolledBackTransaction(() -> assertThat(jdbc.update(sql, args)).isOne()))
                .as(what).doesNotThrowAnyException();
    }

    /** The column's {@code data_type}, {@code is_nullable} and {@code column_default} in the application's schema. */
    private Map<String, Object> column(String table, String column) {
        return jdbc.queryForMap("SELECT data_type, is_nullable, column_default FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", table, column);
    }

    private int columnCount(String table, String column) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", Integer.class,
                table, column);
        return count == null ? 0 : count;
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
