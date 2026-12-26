package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.domain.CorrectionSource;
import in.anytimework.atwbackend.payroll.credit.domain.LateNoticeArrearsStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrection;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollLateNoticeArrears;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollLateNoticeArrearsRepository;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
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
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The schema V85 ({@code V85__late_notice_arrears.sql}, payroll redesign step 2a-3, plan §18 AT) leaves on the real
 * database, read from the catalog and proven with rows:
 *
 * <ul>
 *   <li>{@code payroll_correction}: the source LATE_NOTICE and {@code statutory_category_version_id}, the notice an
 *       arrears header was posted for (RESTRICT). An arrears header names its notice and nothing a person decides (no
 *       attendance decision, no maker, no checker, never self-approved); an attendance header names its decision and
 *       no notice; one arrears header per notice, assignment and day (AT-6).</li>
 *   <li>{@code payroll_credit_statutory}: the line kind ARREARS, always with a base of 0 (AT-3), and allowed below
 *       zero (a rate that went down is a refund).</li>
 *   <li>{@code payroll_anomaly}: room for ARREARS_NOT_AUTOMATIC (21 characters), which names its credit and its notice
 *       (only that kind names a notice), at most once per notice and credit, resolved or not.</li>
 *   <li>{@code payroll_late_notice_arrears}: one progress row per notice (PENDING, DONE, NOT_AUTOMATIC) with its five
 *       CHECKs and its RESTRICT link to the notice, added once by {@code insertIfAbsent}; the entity's state changes
 *       pass the CHECKs.</li>
 * </ul>
 *
 * <p>Each refused row breaks only the rule it is about: PostgreSQL checks a row's CHECKs in the order of their names
 * and reports the first that fails, so every other rule is kept on purpose. The rows are written inside a transaction
 * that is always rolled back, on a credited day {@link CreditTestFixture} commits and deletes after each test. The
 * notices they name are the V68 seed versions (read only) or a cancelled version written inside the same rolled-back
 * transaction, so this test never commits a statutory version and never changes the law the other tests share.</p>
 *
 * <p>V85 adds no index on {@code payroll_credit_statutory.statutory_component_rate_id} (an earlier draft did): the
 * arrears pass reads the candidate days along V83's {@code idx_payroll_credit_app_date} and each day's lines through
 * {@code uq_payroll_credit_statutory_credit_component}, both checked here.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V85MigrationIntegrationTest {

    /** PostgreSQL's SQL states for a broken CHECK, a duplicate unique key and a value too long for its column. */
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String VALUE_TOO_LONG = "22001";
    /** A delete a RESTRICT foreign key refuses: restrict_violation, or foreign_key_violation on some servers. */
    private static final List<String> RESTRICTED_DELETE = List.of("23001", "23503");

    private static final String SOURCE = "chk_payroll_correction_source";
    private static final String ATTENDANCE_SHAPE = "chk_payroll_correction_attendance_shape";
    private static final String LATE_NOTICE_SHAPE = "chk_payroll_correction_late_notice_shape";
    private static final String SELF_APPROVED = "chk_payroll_correction_self_approved";
    private static final String LATE_NOTICE_DAY = "uq_payroll_correction_late_notice_day";
    private static final String LINE_KIND = "chk_payroll_credit_statutory_line_kind";
    private static final String ARREARS_BASE = "chk_payroll_credit_statutory_arrears_base";
    private static final String AMOUNTS_NON_NEGATIVE = "chk_payroll_credit_statutory_amounts_non_negative";
    private static final String ANOMALY_LATE_NOTICE = "chk_payroll_anomaly_late_notice";
    private static final String ANOMALY_NOTICE_CREDIT = "uq_payroll_anomaly_late_notice_credit";
    private static final String CREDIT_REQUIRED = "chk_payroll_anomaly_credit_required_for_type";
    private static final String PROGRESS_STATUS = "chk_payroll_late_notice_arrears_status";
    private static final String PROGRESS_REASON = "chk_payroll_late_notice_arrears_reason";
    private static final String PROGRESS_REASON_NOT_BLANK = "chk_payroll_late_notice_arrears_reason_not_blank";
    private static final String PROGRESS_COMPLETED = "chk_payroll_late_notice_arrears_completed";
    private static final String PROGRESS_PENDING_NOT_COMPLETED =
            "chk_payroll_late_notice_arrears_pending_not_completed";

    /** A Monday (4 Oct 2026 is a Sunday, the test vacancies' week-off), and the next day. */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-05T12:00:00+05:30");
    private static final Instant POSTED_AT = NOW.toInstant();
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);
    private static final String NOTICE_REASON = "Late government notice (ESIC from 01-Apr-2026): ESIC notice of 18 May";
    private static final String CHANGE_SUMMARY = "Arrears: Employee ESIC 0.75% → 1.00% from 01-Apr-2026";
    private static final String ATTENDANCE_REASON = "The check-out was entered late";
    private static final String NOT_ONLY_RATES = "Not only a rate change: the wage ceiling of Employee PF changed";
    /** The new anomaly kind: 21 characters, one more than V74's VARCHAR(20) took. */
    private static final String ARREARS_NOT_AUTOMATIC = "ARREARS_NOT_AUTOMATIC";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollCorrectionRepository headers;
    @Autowired
    private PayrollCreditRepository credits;
    @Autowired
    private PayrollCreditStatutoryRepository statutoryLines;
    @Autowired
    private PayrollLateNoticeArrearsRepository progressRows;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private CreditTestFixture fx;
    /** The V68 seed versions of ESIC and EPF: real notices for the rows to name (never changed here). */
    private UUID esicVersion;
    private UUID epfVersion;
    /** The seed ESIC version's Employee ESIC rate row. */
    private RateRow employeeEsic;

    /** A statutory row and the rate row of one version a line is priced on. */
    private record RateRow(UUID componentId, UUID rateId) {
    }

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        esicVersion = firstVersionOf("ESIC");
        epfVersion = firstVersionOf("EPF");
        employeeEsic = jdbc.queryForObject("SELECT statutory_component_id, id FROM statutory_component_rate "
                        + "WHERE statutory_category_version_id = ? AND name = 'Employee ESIC'",
                (rs, rowNum) -> new RateRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), esicVersion);
    }

    /** The fixture's clean-up deletes the attendance rows (their decisions go with them) and the credited days. */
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

    // ================================================================================================= the catalog

    @Test
    void payrollCorrection_namesItsNotice_withBothShapes_theSourceList_andOneArrearsHeaderPerDay() {
        assertColumn("payroll_correction", "statutory_category_version_id", "uuid", null, true);
        assertThat(foreignKeyDeleteRules("payroll_correction", "statutory_category_version")).as("RESTRICT")
                .containsExactly("r");

        assertThat(constraintDefinition("payroll_correction", SOURCE)).singleElement().asString()
                .startsWith("CHECK").contains("'ATTENDANCE'").contains("'LATE_NOTICE'");
        assertThat(constraintDefinition("payroll_correction", ATTENDANCE_SHAPE)).singleElement().asString()
                .startsWith("CHECK").contains("attendance_approval_id IS NOT NULL")
                .contains("statutory_category_version_id IS NULL");
        assertThat(constraintDefinition("payroll_correction", LATE_NOTICE_SHAPE)).singleElement().asString()
                .startsWith("CHECK").contains("'LATE_NOTICE'").contains("statutory_category_version_id IS NOT NULL")
                .contains("attendance_approval_id IS NULL").contains("requested_by_admin_id IS NULL")
                .contains("approved_by_admin_id IS NULL").contains("NOT self_approved");
        assertThat(constraintDefinition("payroll_correction", LATE_NOTICE_DAY)).singleElement().asString()
                .isEqualTo("UNIQUE (statutory_category_version_id, vacancy_application_id, credit_date)");
        assertThat(constraintDefinition("payroll_correction", SELF_APPROVED)).as("left as V83 made it")
                .singleElement().asString().contains("requested_by_admin_id = approved_by_admin_id");
    }

    @Test
    void payrollCreditStatutory_hasTheArrearsKind_alwaysWithABaseOf0() {
        assertThat(constraintDefinition("payroll_credit_statutory", LINE_KIND)).singleElement().asString()
                .startsWith("CHECK").contains("'CALCULATED'").contains("'CORRECTION'").contains("'ARREARS'");
        assertThat(constraintDefinition("payroll_credit_statutory", ARREARS_BASE)).singleElement().asString()
                .startsWith("CHECK").contains("'ARREARS'").contains("base_amount = ");
        assertThat(constraintDefinition("payroll_credit_statutory", AMOUNTS_NON_NEGATIVE))
                .as("left as V83 made it: it binds CALCULATED lines only").singleElement().asString()
                .contains("'CALCULATED'").doesNotContain("ARREARS");

        // What the arrears pass reads through (V85 adds no index of its own for it).
        assertThat(indexDefinition("payroll_credit", "idx_payroll_credit_app_date")).singleElement().asString()
                .startsWith("CREATE INDEX ").endsWith("payroll_credit USING btree (vacancy_application_id, credit_date)");
        assertThat(indexDefinition("payroll_credit_statutory", "uq_payroll_credit_statutory_credit_component"))
                .singleElement().asString().startsWith("CREATE UNIQUE INDEX ")
                .endsWith("payroll_credit_statutory USING btree (payroll_credit_id, statutory_component_id)");
    }

    @Test
    void payrollAnomaly_hasRoomForTheNewKind_andNamesItsNotice_onThatKindOnly() {
        assertColumn("payroll_anomaly", "anomaly_type", "character varying", 30, false);
        assertColumn("payroll_anomaly", "statutory_category_version_id", "uuid", null, true);
        assertThat(foreignKeyDeleteRules("payroll_anomaly", "statutory_category_version")).as("RESTRICT")
                .containsExactly("r");

        assertThat(constraintDefinition("payroll_anomaly", ANOMALY_LATE_NOTICE)).singleElement().asString()
                .startsWith("CHECK").contains("'ARREARS_NOT_AUTOMATIC'")
                .contains("statutory_category_version_id IS NOT NULL");
        assertThat(constraintDefinition("payroll_anomaly", CREDIT_REQUIRED))
                .as("left as V74 made it: the new kind is credit-level, so it names its credit").singleElement()
                .asString().contains("'MISSING_DOB'").doesNotContain("ARREARS_NOT_AUTOMATIC");
        assertThat(indexDefinition("payroll_anomaly", ANOMALY_NOTICE_CREDIT)).singleElement().asString()
                .startsWith("CREATE UNIQUE INDEX ")
                .contains("payroll_anomaly USING btree (statutory_category_version_id, payroll_credit_id) WHERE ")
                .contains("statutory_category_version_id IS NOT NULL")
                .as("resolved or not: the index has no condition on resolved").doesNotContain("resolved");
    }

    @Test
    void payrollLateNoticeArrears_hasItsColumns_itsKey_itsLinkAndItsChecks() {
        assertColumn("payroll_late_notice_arrears", "statutory_category_version_id", "uuid", null, false);
        assertColumn("payroll_late_notice_arrears", "status", "character varying", 20, false);
        assertColumn("payroll_late_notice_arrears", "not_automatic_reason", "character varying", 1000, true);
        assertColumn("payroll_late_notice_arrears", "last_run_at", "timestamp with time zone", null, true);
        assertColumn("payroll_late_notice_arrears", "completed_at", "timestamp with time zone", null, true);
        assertColumn("payroll_late_notice_arrears", "last_summary", "character varying", 1000, true);
        assertColumn("payroll_late_notice_arrears", "created_at", "timestamp with time zone", null, false);
        assertColumn("payroll_late_notice_arrears", "updated_at", "timestamp with time zone", null, false);
        assertColumn("payroll_late_notice_arrears", "created_by", "character varying", 100, true);
        assertColumn("payroll_late_notice_arrears", "updated_by", "character varying", 100, true);
        assertColumn("payroll_late_notice_arrears", "version", "bigint", null, false);
        assertThat(column("payroll_late_notice_arrears", "version").get("column_default")).isEqualTo("0");

        assertThat(jdbc.queryForList("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                        + "WHERE conrelid = 'payroll_late_notice_arrears'::regclass AND contype = 'p'", String.class))
                .containsExactly("PRIMARY KEY (statutory_category_version_id)");
        assertThat(foreignKeyDeleteRules("payroll_late_notice_arrears", "statutory_category_version")).as("RESTRICT")
                .containsExactly("r");

        assertThat(constraintDefinition("payroll_late_notice_arrears", PROGRESS_STATUS)).singleElement().asString()
                .startsWith("CHECK").contains("'PENDING'").contains("'DONE'").contains("'NOT_AUTOMATIC'");
        for (String check : List.of(PROGRESS_REASON, PROGRESS_REASON_NOT_BLANK, PROGRESS_COMPLETED,
                PROGRESS_PENDING_NOT_COMPLETED)) {
            assertThat(constraintDefinition("payroll_late_notice_arrears", check)).as(check).singleElement()
                    .asString().startsWith("CHECK");
        }
    }

    /**
     * Every link to a notice is RESTRICT (a notice that caused arrears, flagged a credit or was looked at by payroll
     * stays): proven on a cancelled version written in the rolled-back transaction, which nothing else points at, so
     * the link under test is the only thing that can refuse its delete.
     */
    @Test
    void aNoticeThatALinkNames_cantBeDeleted() {
        CreditedDay day = creditedDay();

        assertThatCode(() -> inRolledBackTransaction(() -> assertThat(jdbc.update(
                "DELETE FROM statutory_category_version WHERE id = ?", cancelledVersion())).isOne()))
                .as("a version nothing names is deleted").doesNotThrowAnyException();

        assertNoticeDeleteRefused("payroll_late_notice_arrears",
                notice -> insert("payroll_late_notice_arrears", progress(notice, "PENDING")));
        assertNoticeDeleteRefused("payroll_correction",
                notice -> insert("payroll_correction", lateNoticeHeader(notice, day.assignment(), OCT_5)));
        assertNoticeDeleteRefused("payroll_anomaly",
                notice -> insert("payroll_anomaly", arrearsNotAutomatic(day, notice)));
    }

    // ================================================================================== payroll_correction rows

    /** AT-6: the system posts arrears, so the header names its notice and no decision, maker or checker. */
    @Test
    void anArrearsHeader_namesItsNotice_andNothingAPersonDecides() {
        Assignment a = anAssignment();
        UUID approvalId = fx.decidedDecision(fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null), "NORMAL_DAY", true);
        Map<String, Object> header = lateNoticeHeader(esicVersion, a, OCT_5);

        assertAllowed("an arrears header", "payroll_correction", List.of(header));
        inRolledBackTransaction(() -> {
            PayrollCorrection saved = headers.saveAndFlush(PayrollCorrection.forLateNotice(esicVersion,
                    a.applicationId(), OCT_5, "  " + NOTICE_REASON + "  ", CHANGE_SUMMARY, FINGERPRINT));
            Map<String, Object> row = jdbc.queryForMap("SELECT source, statutory_category_version_id, "
                    + "attendance_approval_id, requested_by_admin_id, approved_by_admin_id, self_approved, reason, "
                    + "change_summary FROM payroll_correction WHERE id = ?", saved.getId());
            assertThat(row.get("source")).isEqualTo("LATE_NOTICE");
            assertThat(row.get("statutory_category_version_id")).isEqualTo(esicVersion);
            assertThat(row.get("attendance_approval_id")).isNull();
            assertThat(row.get("requested_by_admin_id")).isNull();
            assertThat(row.get("approved_by_admin_id")).isNull();
            assertThat(row.get("self_approved")).isEqualTo(false);
            assertThat(row.get("reason")).as("saved trimmed").isEqualTo(NOTICE_REASON);
            assertThat(row.get("change_summary")).isEqualTo(CHANGE_SUMMARY);
            assertThat(saved.getSource()).isEqualTo(CorrectionSource.LATE_NOTICE);
            // The look-up the poster makes under the assignment's lock before it posts a day (served by the unique key).
            assertThat(headers.existsByStatutoryCategoryVersionIdAndVacancyApplicationIdAndCreditDate(esicVersion,
                    a.applicationId(), OCT_5)).isTrue();
            assertThat(headers.existsByStatutoryCategoryVersionIdAndVacancyApplicationIdAndCreditDate(epfVersion,
                    a.applicationId(), OCT_5)).as("another notice").isFalse();
        });

        assertRefusedBy(LATE_NOTICE_SHAPE, "payroll_correction", with(header, "statutory_category_version_id", null));
        assertRefusedBy(LATE_NOTICE_SHAPE, "payroll_correction", with(header, "attendance_approval_id", approvalId));
        assertRefusedBy(LATE_NOTICE_SHAPE, "payroll_correction", with(header, "requested_by_admin_id", fx.adminId()));
        assertRefusedBy(LATE_NOTICE_SHAPE, "payroll_correction", with(header, "approved_by_admin_id", fx.adminId()));
        assertRefusedBy(LATE_NOTICE_SHAPE, "payroll_correction", with(header, "self_approved", true));
    }

    /** An attendance header still names its decision, now never a notice; a source outside the two is refused. */
    @Test
    void anAttendanceHeader_namesItsDecisionAndNoNotice_andTheSourceListIsClosed() {
        Assignment a = anAssignment();
        UUID approvalId = fx.decidedDecision(fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null), "NORMAL_DAY", true);
        Map<String, Object> header = attendanceHeader(approvalId, a);

        assertAllowed("an attendance header", "payroll_correction", List.of(header));
        assertRefusedBy(ATTENDANCE_SHAPE, "payroll_correction", with(header, "statutory_category_version_id",
                esicVersion));
        assertRefusedBy(ATTENDANCE_SHAPE, "payroll_correction", with(header, "attendance_approval_id", null));
        assertRefusedBy(SOURCE, "payroll_correction", with(lateNoticeHeader(esicVersion, a, OCT_5), "source",
                "MANUAL"));
    }

    /** AT-6: one arrears header per notice, assignment and day; attendance headers (no notice) are unaffected. */
    @Test
    void oneArrearsHeaderPerNoticeAssignmentAndDay() {
        Assignment a = anAssignment();
        UUID attendanceId = fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        Map<String, Object> header = lateNoticeHeader(esicVersion, a, OCT_5);

        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> {
            insert("payroll_correction", header);
            insert("payroll_correction", with(header, "id", UUID.randomUUID()));
        }));
        assertThat(thrown).isInstanceOf(DuplicateKeyException.class);
        assertThat(serverError(thrown).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).isEqualTo(LATE_NOTICE_DAY);

        assertAllowed("another notice on the same day", "payroll_correction", List.of(header,
                with(lateNoticeHeader(epfVersion, a, OCT_5), "id", UUID.randomUUID())));
        assertAllowed("the same notice on another day", "payroll_correction", List.of(header,
                lateNoticeHeader(esicVersion, a, OCT_6)));
        UUID firstApproval = fx.correctionApproval(attendanceId);
        UUID secondApproval = fx.correctionApproval(attendanceId);
        assertAllowed("two attendance headers on one day (no notice: NULLs are distinct)", "payroll_correction",
                List.of(attendanceHeader(firstApproval, a), attendanceHeader(secondApproval, a), header));
    }

    // ============================================================================ payroll_credit_statutory rows

    /**
     * AT-3: an arrears line, written as the poster writes it ({@link PayrollCreditStatutory#arrears}) on the
     * correction of a credited day, has a base of 0 and may be below zero (a refund); a base other than 0 is refused,
     * and so is a kind outside the three.
     */
    @Test
    void anArrearsLine_hasABaseOf0_mayBeBelowZero_andTheKindListIsClosed() {
        CreditedDay day = creditedDay();

        inRolledBackTransaction(() -> {
            PayrollCreditStatutory line = postArrears(day, new BigDecimal("-1.25"));
            Map<String, Object> saved = jdbc.queryForMap("SELECT line_kind, base_amount, amount, paid_by, "
                    + "statutory_component_rate_id FROM payroll_credit_statutory WHERE id = ?", line.getId());
            assertThat(saved.get("line_kind")).isEqualTo("ARREARS");
            assertThat((BigDecimal) saved.get("base_amount")).isEqualByComparingTo("0");
            assertThat((BigDecimal) saved.get("amount")).as("a refund").isEqualByComparingTo("-1.25");
            assertThat(saved.get("paid_by")).isEqualTo("WORKER");
            assertThat(saved.get("statutory_component_rate_id")).isEqualTo(employeeEsic.rateId());
            assertThat(line.getLineKind()).isEqualTo(StatutoryLineKind.ARREARS);
        });
        assertThatCode(() -> inRolledBackTransaction(() -> postArrears(day, new BigDecimal("2.5"))))
                .as("an increase").doesNotThrowAnyException();

        assertRefusedBy(ARREARS_BASE, () -> jdbc.update("UPDATE payroll_credit_statutory SET base_amount = 0.000001 "
                + "WHERE id = ?", postArrears(day, new BigDecimal("2.5")).getId()));
        assertRefusedBy(ARREARS_BASE, () -> jdbc.update("UPDATE payroll_credit_statutory SET base_amount = -1000 "
                + "WHERE id = ?", postArrears(day, new BigDecimal("-1.25")).getId()));
        assertRefusedBy(LINE_KIND, () -> jdbc.update("UPDATE payroll_credit_statutory SET line_kind = 'ESTIMATED' "
                + "WHERE id = ?", postArrears(day, new BigDecimal("2.5")).getId()));
    }

    // ===================================================================================== payroll_anomaly rows

    /** AT-2: the new kind fits the column, names its credit and its notice, and is the only kind that names one. */
    @Test
    void anArrearsNotAutomatic_fits_namesItsCreditAndNotice_andNoOtherKindNamesANotice() {
        CreditedDay day = creditedDay();
        Map<String, Object> flagged = arrearsNotAutomatic(day, esicVersion);

        assertAllowed("an ARREARS_NOT_AUTOMATIC naming its credit and notice", "payroll_anomaly", List.of(flagged));
        assertAllowed("resolved by an admin", "payroll_anomaly", List.of(resolved(flagged, fx.adminId())));
        assertRefusedBy(ANOMALY_LATE_NOTICE, "payroll_anomaly", with(flagged, "statutory_category_version_id", null));
        assertRefusedBy(ANOMALY_LATE_NOTICE, "payroll_anomaly",
                with(anomaly(day, "NEGATIVE_NET"), "statutory_category_version_id", esicVersion));
        assertRefusedBy(CREDIT_REQUIRED, "payroll_anomaly", with(flagged, "payroll_credit_id", null));

        Throwable tooLong = catchThrowable(() -> inRolledBackTransaction(() -> insert("payroll_anomaly",
                with(anomaly(day, "NEGATIVE_NET"), "anomaly_type", "X".repeat(31)))));
        assertThat(tooLong).as("31 characters").isInstanceOf(DataAccessException.class);
        assertThat(serverError(tooLong).getSQLState()).isEqualTo(VALUE_TOO_LONG);
    }

    /** A notice flags a credit at most once, resolved or not; another notice may flag the same credit. */
    @Test
    void aNoticeFlagsACreditOnce_resolvedOrNot() {
        CreditedDay day = creditedDay();
        Map<String, Object> flagged = arrearsNotAutomatic(day, esicVersion);

        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> {
            insert("payroll_anomaly", resolved(flagged, fx.adminId()));
            insert("payroll_anomaly", with(flagged, "id", UUID.randomUUID()));
        }));
        assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).isEqualTo(ANOMALY_NOTICE_CREDIT);

        assertAllowed("another notice on the same credit", "payroll_anomaly", List.of(flagged,
                with(arrearsNotAutomatic(day, epfVersion), "id", UUID.randomUUID())));
        assertAllowed("another kind on the same credit (it names no notice)", "payroll_anomaly", List.of(flagged,
                anomaly(day, "CORRECTION_LIMITED")));
    }

    // ========================================================================= payroll_late_notice_arrears rows

    /** AT-10: PENDING has not finished; DONE says when it finished; NOT_AUTOMATIC says why, exactly then. */
    @Test
    void aProgressRow_isPendingDoneOrNotAutomatic_eachWithItsOwnFields() {
        Map<String, Object> pending = progress(esicVersion, "PENDING");
        Map<String, Object> ranOnce = with(with(pending, "last_run_at", NOW), "last_summary",
                "1 day(s) posted (1 credit(s)), 0 line(s) not automatic, 1 failed.");
        Map<String, Object> done = with(with(ranOnce, "status", "DONE"), "completed_at", NOW);
        Map<String, Object> notAutomatic = with(with(with(pending, "status", "NOT_AUTOMATIC"),
                "not_automatic_reason", NOT_ONLY_RATES), "completed_at", NOW);

        assertAllowed("PENDING", "payroll_late_notice_arrears", List.of(pending));
        assertAllowed("PENDING after a pass with a failed day", "payroll_late_notice_arrears", List.of(ranOnce));
        assertAllowed("DONE", "payroll_late_notice_arrears", List.of(done));
        assertAllowed("NOT_AUTOMATIC with its reason", "payroll_late_notice_arrears", List.of(notAutomatic));

        assertRefusedBy(PROGRESS_STATUS, "payroll_late_notice_arrears", with(pending, "status", "RUNNING"));
        assertRefusedBy(PROGRESS_REASON, "payroll_late_notice_arrears",
                with(notAutomatic, "not_automatic_reason", null));
        assertRefusedBy(PROGRESS_REASON, "payroll_late_notice_arrears",
                with(pending, "not_automatic_reason", NOT_ONLY_RATES));
        assertRefusedBy(PROGRESS_REASON, "payroll_late_notice_arrears",
                with(done, "not_automatic_reason", NOT_ONLY_RATES));
        assertRefusedBy(PROGRESS_REASON_NOT_BLANK, "payroll_late_notice_arrears",
                with(notAutomatic, "not_automatic_reason", "   "));
        assertRefusedBy(PROGRESS_COMPLETED, "payroll_late_notice_arrears", with(done, "completed_at", null));
        assertRefusedBy(PROGRESS_PENDING_NOT_COMPLETED, "payroll_late_notice_arrears",
                with(ranOnce, "completed_at", NOW));

        Throwable twice = catchThrowable(() -> inRolledBackTransaction(() -> {
            insert("payroll_late_notice_arrears", pending);
            insert("payroll_late_notice_arrears", done);
        }));
        assertThat(twice).as("one row per notice").isInstanceOf(DuplicateKeyException.class);
        assertThat(serverError(twice).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
    }

    /**
     * The first pass of a notice adds its PENDING row and a second adds nothing ({@code insertIfAbsent} returns 1 then
     * 0); the entity's state changes then pass the table's CHECKs: a pass that leaves it PENDING, DONE, NOT_AUTOMATIC.
     */
    @Test
    void insertIfAbsent_addsAPendingRowOnce_andTheEntitysChangesPassTheChecks() {
        inRolledBackTransaction(() -> {
            UUID notice = cancelledVersion();
            assertThat(progressRows.insertIfAbsent(notice)).isOne();
            assertThat(progressRows.insertIfAbsent(notice)).as("a second pass adds nothing").isZero();

            PayrollLateNoticeArrears row = progressRows.findById(notice).orElseThrow();
            assertThat(row.getId()).isEqualTo(notice);
            assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.PENDING);
            assertThat(row.isFinished()).isFalse();
            assertThat(row.getNotAutomaticReason()).isNull();
            assertThat(row.getLastRunAt()).isNull();
            assertThat(row.getCompletedAt()).isNull();
            assertThat(row.getLastSummary()).isNull();
            assertThat(row.getCreatedBy()).isEqualTo("system");
            assertThat(row.getVersion()).isZero();

            row.markRun(POSTED_AT, "0 day(s) posted (0 credit(s)), 0 line(s) not automatic, 1 failed.");
            progressRows.saveAndFlush(row);
            assertThat(progressOf(notice)).containsEntry("status", "PENDING").containsEntry("completed_at", null);

            row.markDone(POSTED_AT, "1 day(s) posted (1 credit(s)), 0 line(s) not automatic, 0 failed.");
            progressRows.saveAndFlush(row);
            Map<String, Object> done = progressOf(notice);
            assertThat(done.get("status")).isEqualTo("DONE");
            assertThat(done.get("completed_at")).isNotNull();
            assertThat(done.get("last_summary"))
                    .isEqualTo("1 day(s) posted (1 credit(s)), 0 line(s) not automatic, 0 failed.");

            UUID other = cancelledVersion();
            assertThat(progressRows.insertIfAbsent(other)).isOne();
            PayrollLateNoticeArrears otherRow = progressRows.findById(other).orElseThrow();
            otherRow.markNotAutomatic(POSTED_AT, "  " + NOT_ONLY_RATES + "  ");
            progressRows.saveAndFlush(otherRow);
            Map<String, Object> notAutomatic = progressOf(other);
            assertThat(notAutomatic.get("status")).isEqualTo("NOT_AUTOMATIC");
            assertThat(notAutomatic.get("not_automatic_reason")).isEqualTo(NOT_ONLY_RATES);
            assertThat(notAutomatic.get("last_summary")).isEqualTo(NOT_ONLY_RATES);
            assertThat(notAutomatic.get("completed_at")).isNotNull();
        });
    }

    // ================================================================================================== the rows

    /** A Daily assignment in October 2026 with nothing recorded yet. */
    private Assignment anAssignment() {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, null, false);
    }

    /** A worked 5 Oct credited by the real credit writer under the seed law: the credit arrears and anomalies name. */
    private record CreditedDay(Assignment assignment, UUID creditId) {
    }

    private CreditedDay creditedDay() {
        Assignment a = anAssignment();
        UUID attendanceId = fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, OCT_5, attendanceId, SHIFT_START, SHIFT_END))).isEqualTo(1);
        return new CreditedDay(a, fx.credits(a.applicationId()).get(0).id());
    }

    /**
     * What the arrears poster saves for the day (call it inside a transaction): the notice's header, a correction of
     * the day's credit carrying the change, and one ARREARS line of {@code amount} on Employee ESIC (paid by the
     * worker), priced on the seed version's rate row. Returns the line.
     */
    private PayrollCreditStatutory postArrears(CreditedDay day, BigDecimal amount) {
        PayrollCredit original = credits.findById(day.creditId()).orElseThrow();
        PayrollCorrection header = headers.saveAndFlush(PayrollCorrection.forLateNotice(esicVersion,
                day.assignment().applicationId(), OCT_5, NOTICE_REASON, CHANGE_SUMMARY, FINGERPRINT));
        PayrollCredit correction = credits.saveAndFlush(PayrollCredit.correction(original, header.getId(), OCTOBER,
                new PayrollCredit.CorrectionAmounts(BigDecimal.ZERO, amount, BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, false), "{\"test\":\"arrears\"}", false, false, POSTED_AT));
        return statutoryLines.saveAndFlush(PayrollCreditStatutory.arrears(correction.getId(),
                employeeEsic.componentId(), employeeEsic.rateId(), PaidBy.WORKER, amount,
                "Arrears: ₹1,000.00 × (1.00% − 0.75%), late government notice of 20-May-2026"));
    }

    /** An arrears header of {@code notice} on the assignment's day, as the poster writes it: no person in it. */
    private static Map<String, Object> lateNoticeHeader(UUID notice, Assignment a, LocalDate day) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("source", "LATE_NOTICE");
        row.put("statutory_category_version_id", notice);
        row.put("vacancy_application_id", a.applicationId());
        row.put("credit_date", day);
        row.put("reason", NOTICE_REASON);
        row.put("change_summary", CHANGE_SUMMARY);
        row.put("self_approved", false);
        row.put("fingerprint", FINGERPRINT);
        return row;
    }

    /** An attendance header under {@code approvalId}, asked for by the test admin and approved by the second admin. */
    private Map<String, Object> attendanceHeader(UUID approvalId, Assignment a) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("source", "ATTENDANCE");
        row.put("attendance_approval_id", approvalId);
        row.put("vacancy_application_id", a.applicationId());
        row.put("credit_date", OCT_5);
        row.put("reason", ATTENDANCE_REASON);
        row.put("requested_by_admin_id", fx.adminId());
        row.put("approved_by_admin_id", fx.approverId());
        row.put("self_approved", false);
        row.put("fingerprint", FINGERPRINT);
        return row;
    }

    /** An open anomaly of {@code anomalyType} on the credited day (no notice). */
    private static Map<String, Object> anomaly(CreditedDay day, String anomalyType) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("worker_id", day.assignment().workerId());
        row.put("company_id", day.assignment().companyId());
        row.put("payroll_credit_id", day.creditId());
        row.put("anomaly_type", anomalyType);
        row.put("detected_at", NOW);
        row.put("details", "Written by the V85 migration test");
        return row;
    }

    /** An open ARREARS_NOT_AUTOMATIC of {@code notice} on the credited day. */
    private static Map<String, Object> arrearsNotAutomatic(CreditedDay day, UUID notice) {
        return with(anomaly(day, ARREARS_NOT_AUTOMATIC), "statutory_category_version_id", notice);
    }

    /** {@code row} resolved now by {@code adminId}. */
    private static Map<String, Object> resolved(Map<String, Object> row, UUID adminId) {
        Map<String, Object> resolved = with(with(row, "resolved", true), "resolved_at", NOW);
        resolved.put("resolved_by_admin_id", adminId);
        resolved.put("resolution_note", "Settled by hand in the V85 migration test");
        return resolved;
    }

    /** A progress row of {@code notice} with only its status (the other columns empty or at their defaults). */
    private static Map<String, Object> progress(UUID notice, String status) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("statutory_category_version_id", notice);
        row.put("status", status);
        return row;
    }

    /** A copy of {@code row} with one column changed; {@code null} leaves the column out (NULL, or its default). */
    private static Map<String, Object> with(Map<String, Object> row, String column, Object value) {
        Map<String, Object> changed = new LinkedHashMap<>(row);
        changed.put(column, value);
        return changed;
    }

    /** The progress row's state columns, read back with plain SQL. */
    private Map<String, Object> progressOf(UUID notice) {
        return jdbc.queryForMap("SELECT status, not_automatic_reason, completed_at, last_summary "
                + "FROM payroll_late_notice_arrears WHERE statutory_category_version_id = ?", notice);
    }

    /** The id of the category's first live version: its V68 seed. */
    private UUID firstVersionOf(String categoryCode) {
        return jdbc.queryForObject("SELECT v.id FROM statutory_category_version v "
                + "JOIN statutory_category c ON c.id = v.statutory_category_id "
                + "WHERE c.code = ? AND v.status = 'ACTIVE' ORDER BY v.effective_from, v.created_at LIMIT 1",
                UUID.class, categoryCode);
    }

    /**
     * A cancelled late-notice version of ESIC that nothing points at (call it inside a rolled-back transaction): a copy
     * of the seed's rules, with no rate rows, outside the one-live-version-per-date index.
     */
    private UUID cancelledVersion() {
        UUID id = UUID.randomUUID();
        assertThat(jdbc.update("INSERT INTO statutory_category_version (id, statutory_category_id, effective_from, "
                + "category_active, eligibility_rule, wage_limit, eligibility_period, apply_fifty_percent_rule, "
                + "late_notice, reason, status) SELECT ?, statutory_category_id, DATE '2026-03-02', category_active, "
                + "eligibility_rule, wage_limit, eligibility_period, apply_fifty_percent_rule, TRUE, "
                + "'Written by the V85 migration test', 'CANCELLED' FROM statutory_category_version WHERE id = ?",
                id, esicVersion)).isOne();
        return id;
    }

    // ================================================================================================ the checks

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

    /** Asserts that inserting {@code row} into {@code table} (rolled back) breaks exactly the CHECK {@code constraint}. */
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

    /** Asserts that inserting these rows into {@code table} one after another (rolled back) breaks no rule. */
    private void assertAllowed(String what, String table, List<Map<String, Object>> rows) {
        assertThatCode(() -> inRolledBackTransaction(() -> rows.forEach(row -> insert(table, row))))
                .as(what).doesNotThrowAnyException();
    }

    /**
     * Asserts that a cancelled version {@code reference} makes {@code table} point at can't be deleted, and that it is
     * {@code table}'s foreign key that refuses (both rolled back).
     */
    private void assertNoticeDeleteRefused(String table, Consumer<UUID> reference) {
        List<String> foreignKeys = jdbc.queryForList("SELECT conname::text FROM pg_constraint "
                + "WHERE conrelid = ?::text::regclass AND contype = 'f' "
                + "AND confrelid = 'statutory_category_version'::regclass", String.class, table);
        assertThat(foreignKeys).as(table + "'s link to a notice").hasSize(1);
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> {
            UUID notice = cancelledVersion();
            reference.accept(notice);
            jdbc.update("DELETE FROM statutory_category_version WHERE id = ?", notice);
        }));
        assertThat(thrown).as(table).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(table).isIn(RESTRICTED_DELETE);
        assertThat(serverError(thrown).getConstraint()).as(table).isEqualTo(foreignKeys.get(0));
    }

    /** Asserts the column's type, length (for text) and nullability in the application's schema. */
    private void assertColumn(String table, String column, String dataType, Integer maxLength, boolean nullable) {
        Map<String, Object> actual = column(table, column);
        assertThat(actual.get("data_type")).as(table + "." + column).isEqualTo(dataType);
        assertThat(actual.get("character_maximum_length")).as(table + "." + column + " length").isEqualTo(maxLength);
        assertThat(actual.get("is_nullable")).as(table + "." + column + " nullable").isEqualTo(nullable ? "YES" : "NO");
    }

    /** The column's type, length, nullability and default in the application's schema. */
    private Map<String, Object> column(String table, String column) {
        return jdbc.queryForMap("SELECT data_type, character_maximum_length, is_nullable, column_default "
                + "FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?", table, column);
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
