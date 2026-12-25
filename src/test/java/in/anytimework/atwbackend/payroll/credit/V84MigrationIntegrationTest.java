package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrection;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.IST;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The schema V84 ({@code V84__attendance_corrections.sql}, payroll redesign step 2a-2, plan §18 AS) leaves on the real
 * database, read from the catalog and proven with rows (brief §6.2 item 9):
 *
 * <ul>
 *   <li>{@code attendance_approval}: the CORRECTION subject and its columns (the reason, the corrected and prior facts,
 *       the preview the maker reviewed), and the five CHECKs that keep them: only a CORRECTION has them; it always has
 *       its reason, prior status and reviewed preview; it is absent with no facts or worked with two times in order;
 *       no number is negative; billing day never approves it (AS-57).</li>
 *   <li>{@code payroll_correction.change_summary} (AS-61): saved trimmed, at most 500 characters.</li>
 *   <li>{@code payroll_anomaly}: the month a MONTH_NET_NEGATIVE is about ({@code period_month}, the first of a month,
 *       on that kind only), a MONTH_NET_NEGATIVE resolved with no admin (it resolves by itself, AS-62) while every
 *       other kind still needs one, and one open MONTH_NET_NEGATIVE per worker and month.</li>
 *   <li>The indexes: the open-month-net key, the partial corrections-list index and the nightly month-net step's
 *       {@code idx_payroll_credit_updated_at}; the month-net sum is served by V79's
 *       {@code idx_payroll_credit_worker_payroll_month}, so V84 adds no index of its own for it.</li>
 * </ul>
 *
 * <p>Each refused row breaks only the CHECK it is about: PostgreSQL checks a row's CHECKs in the order of their names
 * and reports the first that fails, so every other rule is kept on purpose. The rows are written with plain SQL inside
 * a transaction that is always rolled back, on an attendance row and a credited day {@link CreditTestFixture} commits
 * and deletes after each test. No other test asserts the whole list of {@code payroll_credit} indexes (they look up
 * single indexes by name), so V84's new index needed no change elsewhere.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V84MigrationIntegrationTest {

    /** PostgreSQL's SQL states for a broken CHECK, a duplicate unique key and a value too long for its column. */
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String VALUE_TOO_LONG = "22001";

    private static final String SUBJECT = "chk_attendance_approval_subject";
    private static final String CORRECTION_COLUMNS = "chk_attendance_approval_correction_columns";
    private static final String CORRECTION_REQUIRED = "chk_attendance_approval_correction_required";
    private static final String CORRECTION_FACTS = "chk_attendance_approval_correction_facts";
    private static final String CORRECTION_NUMBERS = "chk_attendance_approval_correction_numbers";
    private static final String CORRECTION_NOT_SYSTEM = "chk_attendance_approval_correction_not_system";
    private static final String PERIOD_MONTH = "chk_payroll_anomaly_period_month";
    private static final String RESOLUTION = "chk_payroll_anomaly_resolution_consistency";
    private static final String CREDIT_REQUIRED = "chk_payroll_anomaly_credit_required_for_type";
    private static final String OPEN_MONTH_NET = "uq_payroll_anomaly_open_month_net";

    /** A Monday (4 Oct 2026 is a Sunday, the test vacancies' week-off). */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-05T12:00:00+05:30");
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);
    private static final String REASON = "The check-out was entered late";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollCorrectionRepository headers;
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
    void attendanceApproval_hasTheCorrectionColumnsAndChecks() {
        assertColumn("attendance_approval", "request_reason", "character varying", 500, true);
        assertColumn("attendance_approval", "corrected_check_in_at", "timestamp with time zone", null, true);
        assertColumn("attendance_approval", "corrected_check_out_at", "timestamp with time zone", null, true);
        assertNumericColumn("attendance_approval", "corrected_units", 10, 2);
        assertColumn("attendance_approval", "corrected_overtime_minutes", "integer", null, true);
        assertColumn("attendance_approval", "marks_absent", "boolean", null, false);
        assertThat(column("attendance_approval", "marks_absent").get("column_default")).isEqualTo("false");
        assertColumn("attendance_approval", "prior_status", "character varying", 30, true);
        assertColumn("attendance_approval", "prior_check_in_at", "timestamp with time zone", null, true);
        assertColumn("attendance_approval", "prior_check_out_at", "timestamp with time zone", null, true);
        assertNumericColumn("attendance_approval", "prior_units", 10, 2);
        assertColumn("attendance_approval", "prior_overtime_minutes", "integer", null, true);
        assertColumn("attendance_approval", "preview_fingerprint", "character varying", 64, true);
        assertNumericColumn("attendance_approval", "preview_gross_change", 14, 6);
        assertNumericColumn("attendance_approval", "preview_net_change", 14, 6);

        assertThat(constraintDefinition("attendance_approval", SUBJECT)).singleElement().asString()
                .startsWith("CHECK").contains("'CORRECTION'").contains("'MANUAL_ENTRY'").contains("'UNITS'");
        for (String check : List.of(CORRECTION_COLUMNS, CORRECTION_REQUIRED, CORRECTION_FACTS, CORRECTION_NUMBERS,
                CORRECTION_NOT_SYSTEM)) {
            assertThat(constraintDefinition("attendance_approval", check)).as(check).singleElement().asString()
                    .startsWith("CHECK");
        }
    }

    @Test
    void theChangeSummaryAndThePeriodMonthColumns_theAnomalyChecks_andTheNewIndexes() {
        assertColumn("payroll_correction", "change_summary", "character varying", 500, true);
        assertColumn("payroll_anomaly", "period_month", "date", null, true);

        assertThat(constraintDefinition("payroll_anomaly", PERIOD_MONTH)).singleElement().asString()
                .startsWith("CHECK").contains("'MONTH_NET_NEGATIVE'").contains("date_trunc");
        assertThat(constraintDefinition("payroll_anomaly", RESOLUTION)).singleElement().asString()
                .startsWith("CHECK").contains("'MONTH_NET_NEGATIVE'");
        assertThat(constraintDefinition("payroll_anomaly", CREDIT_REQUIRED)).as("left as V74 made it")
                .singleElement().asString().contains("'MISSING_DOB'").doesNotContain("MONTH_NET_NEGATIVE");

        assertThat(indexDefinition("payroll_anomaly", OPEN_MONTH_NET)).singleElement().asString()
                .startsWith("CREATE UNIQUE INDEX ")
                .contains("payroll_anomaly USING btree (worker_id, period_month) WHERE ")
                .contains("resolved = false").contains("'MONTH_NET_NEGATIVE'");
        assertThat(indexDefinition("payroll_credit", "idx_payroll_credit_correction_company_month")).singleElement()
                .asString().startsWith("CREATE INDEX ")
                .contains("payroll_credit USING btree (company_id, payroll_month) WHERE ").contains("'CORRECTION'");
        assertThat(indexDefinition("payroll_credit", "idx_payroll_credit_updated_at"))
                .as("the nightly month-net step's credits created or changed since its start").singleElement()
                .asString().startsWith("CREATE INDEX ").endsWith("payroll_credit USING btree (updated_at)");
        assertThat(indexDefinition("payroll_credit", "idx_payroll_credit_worker_payroll_month"))
                .as("V79's index serves the month-net sum (worker, payroll month)").singleElement().asString()
                .startsWith("CREATE INDEX ")
                .endsWith("payroll_credit USING btree (worker_id, payroll_month, credit_date)");
    }

    // ================================================================================ attendance_approval rows

    @Test
    void aCorrection_isAllowed_workedOrAbsent_waitingOrDecidedByAPerson() {
        UUID attendanceId = attendanceRow();
        Map<String, Object> worked = workedCorrection(attendanceId);

        assertAllowed("a waiting worked correction", worked);
        assertAllowed("a waiting absent correction", absentCorrection(attendanceId));
        assertAllowed("with units and overtime minutes", with(with(worked, "corrected_units", new BigDecimal("6.00")),
                "corrected_overtime_minutes", 60));
        assertAllowed("approved by a person", decided(worked, "APPROVED"));
        assertAllowed("self-approved", decided(worked, "SELF_APPROVED"));
    }

    /** brief §6.2 item 9: a CORRECTION without its reason is refused; so is one without its prior status or preview. */
    @Test
    void aCorrectionWithoutItsReasonPriorStatusOrReviewedPreview_isRefused() {
        Map<String, Object> worked = workedCorrection(attendanceRow());

        assertRefusedBy(CORRECTION_REQUIRED, with(worked, "request_reason", null));
        assertRefusedBy(CORRECTION_REQUIRED, with(worked, "request_reason", "   "));
        assertRefusedBy(CORRECTION_REQUIRED, with(worked, "prior_status", null));
        assertRefusedBy(CORRECTION_REQUIRED, with(worked, "preview_fingerprint", FINGERPRINT.toUpperCase()));
        assertRefusedBy(CORRECTION_REQUIRED, with(worked, "preview_fingerprint", "0123456789abcdef"));
        assertRefusedBy(CORRECTION_REQUIRED, with(worked, "preview_gross_change", null));
        assertRefusedBy(CORRECTION_REQUIRED, with(worked, "preview_net_change", null));
    }

    /**
     * The fingerprint is required too ("what the maker reviewed", AS-56). A missing one makes the regular expression
     * {@code NULL}, and a CHECK that comes out {@code NULL} passes, so the CHECK must say {@code preview_fingerprint IS
     * NOT NULL} as well. This test fails until V84 does (reported to the integrator as a change for agent A).
     */
    @Test
    void aCorrectionWithNoPreviewFingerprintAtAll_isRefused() {
        assertRefusedBy(CORRECTION_REQUIRED, with(workedCorrection(attendanceRow()), "preview_fingerprint", null));
    }

    /** Every correction column on another subject (an ordinary approved NORMAL_DAY decision) is refused, one by one. */
    @Test
    void theCorrectionColumns_areRefusedOnEveryOtherSubject() {
        Map<String, Object> normalDay = approvedNormalDay(attendanceRow());
        assertAllowed("an ordinary decision", normalDay);

        Map<String, Object> correctionValues = new LinkedHashMap<>();
        correctionValues.put("request_reason", REASON);
        correctionValues.put("corrected_check_in_at", at(SHIFT_START));
        correctionValues.put("corrected_check_out_at", at(SHIFT_END));
        correctionValues.put("corrected_units", new BigDecimal("1.00"));
        correctionValues.put("corrected_overtime_minutes", 30);
        correctionValues.put("marks_absent", true);
        correctionValues.put("prior_status", "PRESENT");
        correctionValues.put("prior_check_in_at", at(SHIFT_START));
        correctionValues.put("prior_check_out_at", at(SHIFT_END));
        correctionValues.put("prior_units", new BigDecimal("1.00"));
        correctionValues.put("prior_overtime_minutes", 30);
        correctionValues.put("preview_fingerprint", FINGERPRINT);
        correctionValues.put("preview_gross_change", new BigDecimal("1.000000"));
        correctionValues.put("preview_net_change", new BigDecimal("1.000000"));
        correctionValues.forEach((name, value) -> assertRefusedBy(CORRECTION_COLUMNS, with(normalDay, name, value)));
    }

    /** Absent has no facts; worked has both times, the check-out after the check-in. */
    @Test
    void aCorrectionsFacts_areAbsentWithNothing_orWorkedWithTwoTimesInOrder() {
        UUID attendanceId = attendanceRow();
        Map<String, Object> absent = absentCorrection(attendanceId);
        Map<String, Object> worked = workedCorrection(attendanceId);

        assertRefusedBy(CORRECTION_FACTS, with(absent, "corrected_check_in_at", at(SHIFT_START)));
        assertRefusedBy(CORRECTION_FACTS, with(absent, "corrected_check_out_at", at(SHIFT_END)));
        assertRefusedBy(CORRECTION_FACTS, with(absent, "corrected_units", new BigDecimal("2.00")));
        assertRefusedBy(CORRECTION_FACTS, with(absent, "corrected_overtime_minutes", 30));
        assertRefusedBy(CORRECTION_FACTS, with(worked, "corrected_check_in_at", null));
        assertRefusedBy(CORRECTION_FACTS, with(worked, "corrected_check_out_at", null));
        assertRefusedBy(CORRECTION_FACTS, with(worked, "corrected_check_out_at", at(SHIFT_START)));
        assertRefusedBy(CORRECTION_FACTS, with(worked, "corrected_check_out_at", at(LocalTime.of(8, 0))));
    }

    @Test
    void negativeUnitsOrMinutes_areRefused_correctedOrPrior() {
        Map<String, Object> worked = workedCorrection(attendanceRow());

        assertRefusedBy(CORRECTION_NUMBERS, with(worked, "corrected_units", new BigDecimal("-1.00")));
        assertRefusedBy(CORRECTION_NUMBERS, with(worked, "corrected_overtime_minutes", -30));
        assertRefusedBy(CORRECTION_NUMBERS, with(worked, "prior_units", new BigDecimal("-0.50")));
        assertRefusedBy(CORRECTION_NUMBERS, with(worked, "prior_overtime_minutes", -1));
    }

    /** AS-57: a person approves a correction, against the amounts they reviewed; billing day never does. */
    @Test
    void aSystemApprovedCorrection_isRefused() {
        Map<String, Object> systemApproved = with(with(workedCorrection(attendanceRow()), "status",
                "SYSTEM_APPROVED"), "decided_at", NOW);

        assertRefusedBy(CORRECTION_NOT_SYSTEM, systemApproved);
    }

    /** V84 re-created the subject list with CORRECTION added; a subject outside it is still refused. */
    @Test
    void aSubjectOutsideTheList_isStillRefused() {
        assertRefusedBy(SUBJECT, with(approvedNormalDay(attendanceRow()), "subject", "SHIFT_SWAP"));
    }

    // ===================================================================================== payroll_anomaly rows

    /**
     * brief §6.2 item 9: a MONTH_NET_NEGATIVE without its month is refused. The month is the 1st of a month, and only
     * that kind has one (a RELEASE_SHORTFALL, AS-63, names its credit only). Like every credit-level kind it names a
     * credit (V74's CHECK, unchanged).
     */
    @Test
    void aMonthNetNegative_needsItsMonth_theFirstOfIt_andNoOtherKindHasOne() {
        CreditedDay day = creditedDay();
        Map<String, Object> monthNet = with(anomaly(day, "MONTH_NET_NEGATIVE"), "period_month", OCT_1);

        assertAllowed("an open MONTH_NET_NEGATIVE for October", monthNet);
        assertAllowed("a RELEASE_SHORTFALL with no month", anomaly(day, "RELEASE_SHORTFALL"));
        assertRefusedBy(PERIOD_MONTH, with(monthNet, "period_month", null));
        assertRefusedBy(PERIOD_MONTH, with(monthNet, "period_month", LocalDate.of(2026, 10, 15)));
        assertRefusedBy(PERIOD_MONTH, with(anomaly(day, "NEGATIVE_NET"), "period_month", OCT_1));
        assertRefusedBy(PERIOD_MONTH, with(anomaly(day, "RELEASE_SHORTFALL"), "period_month", OCT_1));
        assertRefusedBy(CREDIT_REQUIRED, with(monthNet, "payroll_credit_id", null));
    }

    /** AS-62: a MONTH_NET_NEGATIVE resolves by itself, with no admin; every other kind is still resolved by an admin. */
    @Test
    void aMonthNetNegative_canBeResolvedWithNoAdmin_everyOtherKindStillNeedsOne() {
        CreditedDay day = creditedDay();
        Map<String, Object> monthNet = with(anomaly(day, "MONTH_NET_NEGATIVE"), "period_month", OCT_1);
        Map<String, Object> negativeNet = anomaly(day, "NEGATIVE_NET");

        assertAllowed("a MONTH_NET_NEGATIVE resolved by itself", resolved(monthNet, null));
        assertAllowed("a NEGATIVE_NET resolved by an admin", resolved(negativeNet, fx.adminId()));
        assertRefusedBy(RESOLUTION, resolved(negativeNet, null));
        assertRefusedBy(RESOLUTION, with(resolved(monthNet, null), "resolved_at", null));
        assertRefusedBy(RESOLUTION, with(monthNet, "resolved_by_admin_id", fx.adminId()));
    }

    /** One open MONTH_NET_NEGATIVE per worker and month; a resolved one and other months don't count. */
    @Test
    void oneOpenMonthNetNegativePerWorkerAndMonth() {
        CreditedDay day = creditedDay();
        Map<String, Object> monthNet = with(anomaly(day, "MONTH_NET_NEGATIVE"), "period_month", OCT_1);

        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> {
            insert("payroll_anomaly", monthNet);
            insert("payroll_anomaly", with(monthNet, "id", UUID.randomUUID()));
        }));
        assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).isEqualTo(OPEN_MONTH_NET);

        assertAllowed("an open one next to a resolved one", List.of(resolved(monthNet, null),
                with(monthNet, "id", UUID.randomUUID())));
        assertAllowed("one open per month", List.of(monthNet,
                with(with(monthNet, "id", UUID.randomUUID()), "period_month", NOV_1)));
    }

    // ================================================================================== payroll_correction rows

    /** AS-61: the header keeps attendance's text of the change trimmed, and the column takes at most 500 characters. */
    @Test
    void aHeadersChangeSummary_isSavedTrimmed_andTheColumnRefusesMoreThan500Characters() {
        Assignment a = anAssignment();
        UUID approvalId = fx.decidedDecision(fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null), "NORMAL_DAY", true);

        inRolledBackTransaction(() -> {
            PayrollCorrection header = headers.saveAndFlush(header(a, approvalId, "  Check-out 13:00 → 18:00  "));
            assertThat(changeSummaryOf(header.getId())).isEqualTo("Check-out 13:00 → 18:00");
            assertThat(jdbc.update("UPDATE payroll_correction SET change_summary = ? WHERE id = ?", "x".repeat(500),
                    header.getId())).isOne();
            assertThat(changeSummaryOf(header.getId())).hasSize(500);
        });

        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> {
            PayrollCorrection header = headers.saveAndFlush(header(a, approvalId, null));
            assertThat(changeSummaryOf(header.getId())).as("none sent: none saved").isNull();
            jdbc.update("UPDATE payroll_correction SET change_summary = ? WHERE id = ?", "y".repeat(501),
                    header.getId());
        }));
        assertThat(thrown).isInstanceOf(DataAccessException.class);
        assertThat(serverError(thrown).getSQLState()).isEqualTo(VALUE_TOO_LONG);
        assertThat(fx.correctionHeader(approvalId)).as("both transactions were rolled back").isEmpty();
    }

    // ================================================================================================== the rows

    /** A Daily assignment in October 2026 with nothing recorded yet. */
    private Assignment anAssignment() {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, null, false);
    }

    /** A PRESENT 5 Oct (09:00-18:00) of a new assignment, with no decision yet: the decisions here belong to it. */
    private UUID attendanceRow() {
        return fx.present(anAssignment(), OCT_5, SHIFT_START, SHIFT_END, null);
    }

    /** A worked 5 Oct credited by the real credit writer: the credit, worker and company an anomaly names. */
    private record CreditedDay(UUID creditId, UUID workerId, UUID companyId) {
    }

    private CreditedDay creditedDay() {
        Assignment a = anAssignment();
        UUID attendanceId = fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, OCT_5, attendanceId, SHIFT_START, SHIFT_END))).isEqualTo(1);
        return new CreditedDay(fx.credits(a.applicationId()).get(0).id(), a.workerId(), a.companyId());
    }

    /**
     * A waiting CORRECTION of a worked day that keeps every rule: the maker's reason, the corrected times (09:00 to
     * 18:00), the day as it was (PRESENT 09:00 to 13:00) and the preview reviewed.
     */
    private Map<String, Object> workedCorrection(UUID attendanceId) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("attendance_id", attendanceId);
        row.put("subject", "CORRECTION");
        row.put("status", "PENDING");
        row.put("requested_by_admin_id", fx.adminId());
        row.put("requested_at", NOW);
        row.put("request_reason", REASON);
        row.put("corrected_check_in_at", at(SHIFT_START));
        row.put("corrected_check_out_at", at(SHIFT_END));
        row.put("prior_status", "PRESENT");
        row.put("prior_check_in_at", at(SHIFT_START));
        row.put("prior_check_out_at", at(LocalTime.of(13, 0)));
        row.put("preview_fingerprint", FINGERPRINT);
        row.put("preview_gross_change", new BigDecimal("444.444444"));
        row.put("preview_net_change", new BigDecimal("391.111111"));
        return row;
    }

    /** The same correction marking the day absent: no corrected times. */
    private Map<String, Object> absentCorrection(UUID attendanceId) {
        Map<String, Object> row = with(workedCorrection(attendanceId), "marks_absent", true);
        row.remove("corrected_check_in_at");
        row.remove("corrected_check_out_at");
        row.put("preview_gross_change", new BigDecimal("-555.555556"));
        row.put("preview_net_change", new BigDecimal("-488.888889"));
        return row;
    }

    /** An ordinary NORMAL_DAY decision, approved now by the test admin: none of the correction columns. */
    private Map<String, Object> approvedNormalDay(UUID attendanceId) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("attendance_id", attendanceId);
        row.put("subject", "NORMAL_DAY");
        row.put("status", "APPROVED");
        row.put("requested_at", NOW);
        row.put("decided_by_admin_id", fx.adminId());
        row.put("decided_at", NOW);
        return row;
    }

    /** {@code row} decided now by the test admin with {@code status} (APPROVED or SELF_APPROVED). */
    private Map<String, Object> decided(Map<String, Object> row, String status) {
        return with(with(with(row, "status", status), "decided_by_admin_id", fx.adminId()), "decided_at", NOW);
    }

    /** An open anomaly of {@code anomalyType} on the credited day. */
    private static Map<String, Object> anomaly(CreditedDay day, String anomalyType) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("worker_id", day.workerId());
        row.put("company_id", day.companyId());
        row.put("payroll_credit_id", day.creditId());
        row.put("anomaly_type", anomalyType);
        row.put("detected_at", NOW);
        row.put("details", "Written by the V84 migration test");
        return row;
    }

    /** {@code row} resolved now, by {@code adminId} ({@code null}: by itself). */
    private static Map<String, Object> resolved(Map<String, Object> row, UUID adminId) {
        Map<String, Object> resolved = with(with(row, "resolved", true), "resolved_at", NOW);
        resolved.put("resolved_by_admin_id", adminId);
        resolved.put("resolution_note", "Resolved in the V84 migration test");
        return resolved;
    }

    /** A copy of {@code row} with one column changed; {@code null} leaves the column out (NULL, or its default). */
    private static Map<String, Object> with(Map<String, Object> row, String column, Object value) {
        Map<String, Object> changed = new LinkedHashMap<>(row);
        changed.put(column, value);
        return changed;
    }

    /** A header the correction engine would save for the approval, self-approved by the test admin. */
    private PayrollCorrection header(Assignment a, UUID approvalId, String changeSummary) {
        return PayrollCorrection.forAttendance(approvalId, a.applicationId(), OCT_5, REASON, fx.adminId(),
                fx.adminId(), true, FINGERPRINT, changeSummary);
    }

    private String changeSummaryOf(UUID headerId) {
        return jdbc.queryForObject("SELECT change_summary FROM payroll_correction WHERE id = ?", String.class,
                headerId);
    }

    /** {@code time} IST on 5 Oct, as a timestamp with offset. */
    private static OffsetDateTime at(LocalTime time) {
        return OCT_5.atTime(time).atZone(IST).toOffsetDateTime();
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

    /** The table a row of these tests goes to: a decision has an attendance row, an anomaly a type. */
    private static String tableOf(Map<String, Object> row) {
        return row.containsKey("anomaly_type") ? "payroll_anomaly" : "attendance_approval";
    }

    /** Asserts that inserting {@code row} (rolled back) breaks exactly the CHECK {@code constraint}. */
    private void assertRefusedBy(String constraint, Map<String, Object> row) {
        Throwable thrown = catchThrowable(() -> inRolledBackTransaction(() -> insert(tableOf(row), row)));
        assertThat(thrown).as(constraint + " for " + row).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(thrown).getSQLState()).as(constraint + " for " + row).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(thrown).getConstraint()).as("the rule that refused " + row).isEqualTo(constraint);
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

    /** Asserts a nullable NUMERIC(precision, scale) column. */
    private void assertNumericColumn(String table, String column, int precision, int scale) {
        Map<String, Object> actual = column(table, column);
        assertThat(actual.get("data_type")).as(table + "." + column).isEqualTo("numeric");
        assertThat(actual.get("numeric_precision")).as(table + "." + column + " precision").isEqualTo(precision);
        assertThat(actual.get("numeric_scale")).as(table + "." + column + " scale").isEqualTo(scale);
        assertThat(actual.get("is_nullable")).as(table + "." + column + " nullable").isEqualTo("YES");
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
