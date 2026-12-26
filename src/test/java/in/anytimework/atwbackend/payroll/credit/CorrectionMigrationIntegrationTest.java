package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.domain.CorrectionSource;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrection;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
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
 * The schema V83 ({@code V83__payroll_corrections.sql}, payroll redesign step 2a-1, plan §18 AS) leaves on the real
 * database, read from the catalog and proven with rows:
 *
 * <ul>
 *   <li>{@code payroll_correction}, one header per posted correction: its columns, one header per attendance decision
 *       (the idempotency key), its five CHECKs, what its foreign keys do on delete, and its (assignment, date)
 *       index.</li>
 *   <li>{@code payroll_credit}: the link to the header, the CHECK that ties both links to the CORRECTION type, the
 *       one-credit-per-day-and-type index that now leaves corrections out, the plain (assignment, date) index, one
 *       correction per header and original, and the four sign CHECKs that now let only a correction be negative (the
 *       other credit CHECKs unchanged).</li>
 *   <li>The lines: an arrears earning line always names its component; a statutory line has a kind (no default), and
 *       only an engine-worked (CALCULATED) line must be non-negative. V85 (step 2a-3) adds the statutory kind ARREARS,
 *       always with a base of 0.</li>
 * </ul>
 *
 * <p>A correction is posted the way the correction engine posts it: the header through
 * {@link PayrollCorrectionRepository}, the credit through {@link PayrollCredit#correction} and
 * {@link PayrollCreditRepository}, its lines through {@link PayrollCreditEarning#arrears} and
 * {@link PayrollCreditStatutory#correction} - so the test also proves the entities map the new columns (the context
 * starts only when Hibernate's schema validation accepts them). The original credit is made by the real credit writer
 * ({@link PayrollCreditIngestionService#ingestDay}) from {@link CreditTestFixture}'s data, and the approval is a
 * decided attendance decision the fixture inserts. Those rows are committed and deleted after each test by the
 * fixture's clean-up. A row that breaks a rule is written inside a transaction that is always rolled back. V83's guard
 * (no credit may be a correction before it ran) ran once when the migration was applied and can't be replayed
 * here.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CorrectionMigrationIntegrationTest {

    /** PostgreSQL's SQL states for a broken CHECK and a unique key. */
    private static final String CHECK_VIOLATION = "23514";
    /**
     * The SQL states of a delete that an ON DELETE RESTRICT foreign key refuses: the local PostgreSQL 18 reports
     * restrict_violation (23001); foreign_key_violation (23503) is accepted too, so the test doesn't depend on the
     * server's version. The constraint name is what the assertions pin.
     */
    private static final List<String> RESTRICTED_DELETE = List.of("23001", "23503");
    private static final String UNIQUE_VIOLATION = "23505";
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final Instant POSTED_AT = Instant.parse("2026-11-05T06:30:00Z");
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);
    private static final String REASON = "Check-out was entered an hour late";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollCorrectionRepository headers;
    @Autowired
    private PayrollCreditRepository credits;
    @Autowired
    private PayrollCreditEarningRepository earnings;
    @Autowired
    private PayrollCreditStatutoryRepository statutory;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private CreditTestFixture fx;

    /** What {@link #post} saved: the day's original credit, the approval, its header, the correction and its lines. */
    private record Posted(Assignment assignment, UUID attendanceId, PayrollCredit original, UUID approvalId,
                          PayrollCorrection header, PayrollCredit correction, PayrollCreditEarning arrears,
                          PayrollCreditStatutory statutoryLine) {
    }

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
    }

    /**
     * The fixture's clean-up deletes the correction credits before their originals and the headers before the
     * attendance decisions and assignments they point at (each is held by what points at it: RESTRICT).
     */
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
    void theHeaderTable_hasItsColumns_oneHeaderPerDecision_itsChecks_foreignKeysAndIndex() {
        assertColumn("payroll_correction", "id", "uuid", null, false);
        assertColumn("payroll_correction", "source", "character varying", 20, false);
        assertColumn("payroll_correction", "attendance_approval_id", "uuid", null, true);
        assertColumn("payroll_correction", "vacancy_application_id", "uuid", null, false);
        assertColumn("payroll_correction", "credit_date", "date", null, false);
        assertColumn("payroll_correction", "reason", "character varying", 500, false);
        assertColumn("payroll_correction", "requested_by_admin_id", "uuid", null, true);
        assertColumn("payroll_correction", "approved_by_admin_id", "uuid", null, true);
        assertColumn("payroll_correction", "self_approved", "boolean", null, false);
        assertColumn("payroll_correction", "fingerprint", "character varying", 64, false);
        assertColumn("payroll_correction", "created_at", "timestamp with time zone", null, false);
        assertColumn("payroll_correction", "version", "bigint", null, false);

        assertThat(constraintDefinition("payroll_correction", "uq_payroll_correction_attendance_approval"))
                .containsExactly("UNIQUE (attendance_approval_id)");
        assertThat(constraintDefinition("payroll_correction", "chk_payroll_correction_source")).singleElement()
                .asString().startsWith("CHECK").contains("'ATTENDANCE'");
        for (String check : List.of("chk_payroll_correction_attendance_shape",
                "chk_payroll_correction_reason_not_blank", "chk_payroll_correction_fingerprint",
                "chk_payroll_correction_self_approved")) {
            assertThat(constraintDefinition("payroll_correction", check)).as(check).singleElement().asString()
                    .startsWith("CHECK");
        }

        assertThat(foreignKeyDeleteRules("payroll_correction", "attendance_approval")).as("RESTRICT")
                .containsExactly("r");
        assertThat(foreignKeyDeleteRules("payroll_correction", "vacancy_application")).as("RESTRICT")
                .containsExactly("r");
        assertThat(foreignKeyDeleteRules("payroll_correction", "admin_user")).as("SET NULL, maker and checker")
                .containsExactly("n", "n");
        assertThat(indexDefinition("payroll_correction", "idx_payroll_correction_assignment_date")).singleElement()
                .asString().startsWith("CREATE INDEX ")
                .endsWith("payroll_correction USING btree (vacancy_application_id, credit_date)");
    }

    @Test
    void aCreditLinksToItsHeader_andTheCreditIndexesLeaveCorrectionsOutOfTheDaysKey() {
        assertColumn("payroll_credit", "payroll_correction_id", "uuid", null, true);
        assertThat(foreignKeyDeleteRules("payroll_credit", "payroll_correction")).as("RESTRICT").containsExactly("r");
        assertThat(foreignKeyDeleteRules("payroll_credit", "payroll_credit")).as("corrects_credit_id, RESTRICT (V74)")
                .containsExactly("r");
        assertThat(constraintDefinition("payroll_credit", "chk_payroll_credit_correction_links")).singleElement()
                .asString().startsWith("CHECK").contains("'CORRECTION'").contains("corrects_credit_id IS NOT NULL")
                .contains("payroll_correction_id IS NOT NULL");

        assertThat(indexDefinition("payroll_credit", "uq_payroll_credit_app_date_type")).singleElement().asString()
                .startsWith("CREATE UNIQUE INDEX ")
                .contains("payroll_credit USING btree (vacancy_application_id, credit_date, credit_type) WHERE ")
                .contains("'CORRECTION'"); // V86 re-created it to leave out MONTH_END_ADJUSTMENT rows too
        assertThat(indexDefinition("payroll_credit", "idx_payroll_credit_app_date")).singleElement().asString()
                .startsWith("CREATE INDEX ")
                .endsWith("payroll_credit USING btree (vacancy_application_id, credit_date)");
        assertThat(indexDefinition("payroll_credit", "uq_payroll_credit_correction_original")).singleElement()
                .asString().startsWith("CREATE UNIQUE INDEX ")
                .contains("payroll_credit USING btree (payroll_correction_id, corrects_credit_id) WHERE ")
                .contains("= 'CORRECTION'");
        assertThat(indexDefinition("payroll_credit", "idx_payroll_credit_corrects_credit")).singleElement().asString()
                .startsWith("CREATE INDEX ").contains("payroll_credit USING btree (corrects_credit_id) WHERE ")
                .contains("corrects_credit_id IS NOT NULL");
    }

    @Test
    void theFourSignChecksExemptACorrection_andTheOtherCreditChecksAreUnchanged() {
        for (String check : List.of("chk_payroll_credit_gross_amount_non_negative",
                "chk_payroll_credit_statutory_totals_non_negative", "chk_payroll_credit_fund_total_range",
                "chk_payroll_credit_min_wage_top_up_non_negative")) {
            assertThat(constraintDefinition("payroll_credit", check)).as(check).singleElement().asString()
                    .startsWith("CHECK").contains("'CORRECTION'");
        }
        for (String check : List.of("chk_payroll_credit_net_adds_up", "chk_payroll_credit_deductions_non_negative",
                "chk_payroll_credit_overtime_minutes", "chk_payroll_credit_not_its_own_correction")) {
            assertThat(constraintDefinition("payroll_credit", check)).as(check).singleElement().asString()
                    .startsWith("CHECK").doesNotContain("'CORRECTION'");
        }
    }

    @Test
    void anArrearsLineNamesItsComponent_andAStatutoryLineHasAKind_calculatedByDefault() {
        assertThat(constraintDefinition("payroll_credit_earning", "chk_payroll_credit_earning_arrears_component"))
                .singleElement().asString().startsWith("CHECK").contains("'ARREARS'")
                .contains("pay_component_id IS NOT NULL");

        Map<String, Object> lineKind = column("payroll_credit_statutory", "line_kind");
        assertThat(lineKind.get("data_type")).isEqualTo("character varying");
        assertThat(lineKind.get("character_maximum_length")).isEqualTo(20);
        assertThat(lineKind.get("is_nullable")).isEqualTo("NO");
        assertThat(lineKind.get("column_default")).as("the app version before V83 saves lines without a kind")
                .asString().contains("'CALCULATED'");
        assertThat(constraintDefinition("payroll_credit_statutory", "chk_payroll_credit_statutory_line_kind"))
                .singleElement().asString().startsWith("CHECK").contains("'CALCULATED'").contains("'CORRECTION'");
        assertThat(constraintDefinition("payroll_credit_statutory",
                "chk_payroll_credit_statutory_amounts_non_negative"))
                .singleElement().asString().startsWith("CHECK").contains("'CALCULATED'");
    }

    // ==================================================================================================== the rows

    /**
     * A correction posted under its header is saved with its lines and read back as written; a second approved change
     * of the same day posts a second correction of the same original (a day may be corrected more than once). The day
     * chain is the original first, then its corrections, and the header's credits are found by their link.
     */
    @Test
    void aPostedCorrection_isSavedWithItsLines_andIsReadBackWithItsOriginalAsTheDaysChain() {
        Posted p = post();

        PayrollCorrection header = headers.findByAttendanceApprovalId(p.approvalId()).orElseThrow();
        assertThat(header.getId()).isEqualTo(p.header().getId());
        assertThat(header.getSource()).isEqualTo(CorrectionSource.ATTENDANCE);
        assertThat(header.getVacancyApplicationId()).isEqualTo(p.assignment().applicationId());
        assertThat(header.getCreditDate()).isEqualTo(OCT_1);
        assertThat(header.getReason()).isEqualTo(REASON);
        assertThat(header.getRequestedByAdminId()).isEqualTo(fx.adminId());
        assertThat(header.getApprovedByAdminId()).isEqualTo(fx.adminId());
        assertThat(header.isSelfApproved()).isTrue();
        assertThat(header.getFingerprint()).isEqualTo(FINGERPRINT);
        assertThat(headers.findByAttendanceApprovalId(UUID.randomUUID())).isEmpty();

        PayrollCredit correction = credits.findById(p.correction().getId()).orElseThrow();
        assertThat(correction.getCreditType()).isEqualTo(CreditType.CORRECTION);
        assertThat(correction.getCorrectsCreditId()).isEqualTo(p.original().getId());
        assertThat(correction.getPayrollCorrectionId()).isEqualTo(header.getId());
        assertThat(correction.getCreditDate()).isEqualTo(OCT_1);
        assertThat(correction.getPayrollYearMonth()).isEqualTo(OCTOBER);
        assertThat(correction.getAttendanceId()).isEqualTo(p.attendanceId());
        assertThat(correction.getGrossAmount()).isEqualByComparingTo("-87.5");
        assertThat(correction.getTotalDeductionsApplied()).isZero();
        assertThat(correction.getOvertimeMinutes()).isNull();
        assertThat(correction.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(correction.getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);

        assertThat(earnings.findByPayrollCreditIdIn(List.of(correction.getId()))).singleElement()
                .satisfies(line -> {
                    assertThat(line.getLineKind()).isEqualTo(EarningLineKind.ARREARS);
                    assertThat(line.getAmount()).isEqualByComparingTo("-87.5");
                });
        assertThat(statutory.findByPayrollCreditIdIn(List.of(correction.getId()))).singleElement()
                .satisfies(line -> {
                    assertThat(line.getLineKind()).isEqualTo(StatutoryLineKind.CORRECTION);
                    assertThat(line.getAmount()).isEqualByComparingTo("-10.5");
                });
        assertThat(statutory.findByPayrollCreditIdIn(List.of(p.original().getId())))
                .as("the engine's lines are CALCULATED").isNotEmpty()
                .allSatisfy(line -> assertThat(line.getLineKind()).isEqualTo(StatutoryLineKind.CALCULATED));

        // A second approved change of the same day: a second header corrects the same original again.
        UUID lateArrival = fx.decidedDecision(p.attendanceId(), "LATE_ARRIVAL", true);
        PayrollCorrection second = headers.saveAndFlush(PayrollCorrection.forAttendance(lateArrival,
                p.assignment().applicationId(), OCT_1, "Late arrival approved after all", fx.adminId(),
                fx.adminId(), true, "f".repeat(64)));
        PayrollCredit again = credits.saveAndFlush(PayrollCredit.correction(p.original(), second.getId(), OCTOBER,
                amounts("20", "0", "0"), "{\"test\":\"second correction\"}", false, false, POSTED_AT));

        UUID assignmentId = p.assignment().applicationId();
        List<PayrollCredit> chain = credits.findDayChain(assignmentId, OCT_1);
        assertThat(chain).extracting(PayrollCredit::getId).as("the original first")
                .startsWith(p.original().getId())
                .containsExactlyInAnyOrder(p.original().getId(), p.correction().getId(), again.getId());
        assertThat(chain).filteredOn(credit -> second.getId().equals(credit.getPayrollCorrectionId()))
                .extracting(PayrollCredit::getId).containsExactly(again.getId());
        assertThat(credits.findCreditTypes(assignmentId, OCT_1))
                .containsExactlyInAnyOrder(CreditType.DAY, CreditType.CORRECTION, CreditType.CORRECTION);
        assertThat(credits.existsByVacancyApplicationIdAndCreditDate(assignmentId, OCT_1)).isTrue();
        assertThat(credits.findDayChain(assignmentId, OCT_1.plusDays(1))).isEmpty();
    }

    /** A header breaking one of its rules is refused; a second header for the same decision is refused. */
    @Test
    void theHeaderRules_refuseABadHeader_andASecondHeaderForTheSameDecision() {
        Posted p = post();
        UUID id = p.header().getId();

        assertRefusedBy("chk_payroll_correction_source",
                "UPDATE payroll_correction SET source = 'MANUAL' WHERE id = ?", id);
        assertRefusedBy("chk_payroll_correction_attendance_shape",
                "UPDATE payroll_correction SET attendance_approval_id = NULL WHERE id = ?", id);
        assertRefusedBy("chk_payroll_correction_reason_not_blank",
                "UPDATE payroll_correction SET reason = '   ' WHERE id = ?", id);
        assertRefusedBy("chk_payroll_correction_fingerprint",
                "UPDATE payroll_correction SET fingerprint = upper(fingerprint) WHERE id = ?", id);
        assertRefusedBy("chk_payroll_correction_self_approved",
                "UPDATE payroll_correction SET approved_by_admin_id = ? WHERE id = ?", fx.approverId(), id);
        assertAllowed("a self-approval whose checker was deleted (ON DELETE SET NULL empties one column at a time)",
                "UPDATE payroll_correction SET approved_by_admin_id = NULL WHERE id = ?", id);
        assertAllowed("a maker and checker that differ, when it isn't a self-approval",
                "UPDATE payroll_correction SET self_approved = FALSE, approved_by_admin_id = ? WHERE id = ?",
                fx.approverId(), id);

        Throwable secondHeader = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(
                "INSERT INTO payroll_correction (id, source, attendance_approval_id, vacancy_application_id, "
                        + "credit_date, reason, requested_by_admin_id, approved_by_admin_id, self_approved, "
                        + "fingerprint) "
                        + "SELECT ?, source, attendance_approval_id, vacancy_application_id, credit_date, reason, "
                        + "requested_by_admin_id, approved_by_admin_id, self_approved, fingerprint "
                        + "FROM payroll_correction WHERE id = ?", UUID.randomUUID(), id)));
        assertThat(secondHeader).isInstanceOf(DuplicateKeyException.class);
        assertThat(serverError(secondHeader).getSQLState()).isEqualTo(UNIQUE_VIOLATION);
        assertThat(serverError(secondHeader).getConstraint()).isEqualTo("uq_payroll_correction_attendance_approval");

        assertThat(jdbc.queryForMap("SELECT source, reason, fingerprint, self_approved, approved_by_admin_id "
                + "FROM payroll_correction WHERE id = ?", id))
                .as("every change was rolled back")
                .containsEntry("source", "ATTENDANCE").containsEntry("reason", REASON)
                .containsEntry("fingerprint", FINGERPRINT).containsEntry("self_approved", true)
                .containsEntry("approved_by_admin_id", fx.adminId());
    }

    /**
     * Both links belong to a correction and to nothing else; an original credit still can't be negative while a
     * correction can; a header corrects an original once; and a second original of the same day and type is still
     * refused (the partial index leaves only corrections out).
     */
    @Test
    void theCreditRules_tieBothLinksToACorrection_letOnlyACorrectionBeNegative_andKeepTheKeys() {
        Posted p = post();
        UUID original = p.original().getId();
        UUID correction = p.correction().getId();
        String links = "chk_payroll_credit_correction_links";

        assertRefusedBy(links, "UPDATE payroll_credit SET payroll_correction_id = ? WHERE id = ?", p.header().getId(),
                original);
        assertRefusedBy(links, "UPDATE payroll_credit SET corrects_credit_id = ? WHERE id = ?", correction, original);
        assertRefusedBy(links, "UPDATE payroll_credit SET payroll_correction_id = NULL WHERE id = ?", correction);
        assertRefusedBy(links, "UPDATE payroll_credit SET corrects_credit_id = NULL WHERE id = ?", correction);

        // An original credit still can't carry a negative amount (each update breaks exactly one rule)...
        assertRefusedBy("chk_payroll_credit_min_wage_top_up_non_negative",
                "UPDATE payroll_credit SET min_wage_top_up = -1 WHERE id = ?", original);
        assertRefusedBy("chk_payroll_credit_statutory_totals_non_negative",
                "UPDATE payroll_credit SET company_statutory_total = -1 WHERE id = ?", original);
        assertRefusedBy("chk_payroll_credit_fund_total_range",
                "UPDATE payroll_credit SET fund_total = gross_amount + 1, "
                        + "net_amount = gross_amount - worker_statutory_total - (gross_amount + 1) "
                        + "- total_deductions_applied WHERE id = ?", original);
        // ...while a correction may (its gross and statutory change are already negative).
        assertAllowed("a correction's negative fund change and top-up",
                "UPDATE payroll_credit SET fund_total = -5, net_amount = net_amount + 5, min_wage_top_up = -1 "
                        + "WHERE id = ?", correction);

        Throwable twice = catchThrowable(() -> inRolledBackTransaction(() -> credits.saveAndFlush(
                PayrollCredit.correction(p.original(), p.header().getId(), OCTOBER, amounts("1", "0", "0"), "{}",
                        false, false, POSTED_AT))));
        assertThat(twice).as("the same header correcting the same original again")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(twice).getConstraint()).isEqualTo("uq_payroll_credit_correction_original");

        Throwable secondDay = catchThrowable(() -> inRolledBackTransaction(() -> credits.saveAndFlush(
                new PayrollCredit(sameDayAgain(p.original())))));
        assertThat(secondDay).as("a second DAY credit for the day").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(secondDay).getConstraint()).isEqualTo("uq_payroll_credit_app_date_type");

        assertThat(fx.credits(p.assignment().applicationId())).as("every change was rolled back")
                .extracting(CreditRow::type).containsExactlyInAnyOrder("DAY", "CORRECTION");
    }

    /**
     * An arrears line always names its component and only a component line must be non-negative; a statutory line
     * always has a kind, from the three allowed (V85 added ARREARS), and only a CALCULATED one must be non-negative; a
     * statutory ARREARS line (a late notice's rate difference, step 2a-3) always has a base of 0 and may be negative.
     */
    @Test
    void theLineRules_refuseAnArrearsLineWithoutItsComponent_andALineWithoutAKindIsCalculated() {
        Posted p = post();
        UUID arrears = p.arrears().getId();
        UUID statutoryLine = p.statutoryLine().getId();

        assertRefusedBy("chk_payroll_credit_earning_arrears_component",
                "UPDATE payroll_credit_earning SET pay_component_id = NULL WHERE id = ?", arrears);
        assertRefusedBy("chk_payroll_credit_earning_component_amount_non_negative",
                "UPDATE payroll_credit_earning SET line_kind = 'COMPONENT' WHERE id = ?", arrears);
        assertRefusedBy("chk_payroll_credit_statutory_amounts_non_negative",
                "UPDATE payroll_credit_statutory SET line_kind = 'CALCULATED' WHERE id = ?", statutoryLine);
        assertRefusedBy("chk_payroll_credit_statutory_line_kind",
                "UPDATE payroll_credit_statutory SET line_kind = 'MANUAL' WHERE id = ?", statutoryLine);
        // V85: ARREARS is a kind now, but an arrears line pays no new wages, so its base is always 0 (the correction
        // line's base here is -87.50)...
        assertRefusedBy("chk_payroll_credit_statutory_arrears_base",
                "UPDATE payroll_credit_statutory SET line_kind = 'ARREARS' WHERE id = ?", statutoryLine);
        // ...and with a base of 0 its amount may be below zero (a rate that went down is a refund).
        assertAllowed("an ARREARS line with a base of 0 and a negative amount",
                "UPDATE payroll_credit_statutory SET line_kind = 'ARREARS', base_amount = 0 WHERE id = ?",
                statutoryLine);
        assertAllowed("a correction's larger negative statutory change",
                "UPDATE payroll_credit_statutory SET amount = amount - 1, base_amount = base_amount - 1 WHERE id = ?",
                statutoryLine);

        UUID originalId = p.original().getId();
        UUID componentId = p.statutoryLine().getStatutoryComponentId();
        UUID rateId = p.statutoryLine().getStatutoryComponentRateId();
        String deleteOriginalsLine = "DELETE FROM payroll_credit_statutory "
                + "WHERE payroll_credit_id = ? AND statutory_component_id = ?";
        String insertWithoutKind = "INSERT INTO payroll_credit_statutory (id, payroll_credit_id, "
                + "statutory_component_id, statutory_component_rate_id, paid_by, base_amount, amount) "
                + "VALUES (?, ?, ?, ?, 'WORKER', 0, ?)";
        inRolledBackTransaction(() -> {
            UUID line = UUID.randomUUID();
            jdbc.update(deleteOriginalsLine, originalId, componentId);
            jdbc.update(insertWithoutKind, line, originalId, componentId, rateId, 0);
            assertThat(jdbc.queryForObject("SELECT line_kind FROM payroll_credit_statutory WHERE id = ?",
                    String.class, line)).as("a line saved without its kind (the app version before V83)")
                    .isEqualTo("CALCULATED");
        });
        Throwable negativeWithoutKind = catchThrowable(() -> inRolledBackTransaction(() -> {
            jdbc.update(deleteOriginalsLine, originalId, componentId);
            jdbc.update(insertWithoutKind, UUID.randomUUID(), originalId, componentId, rateId, -1);
        }));
        assertThat(negativeWithoutKind).as("a negative line without its kind is a CALCULATED one, so it is refused")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(negativeWithoutKind).getSQLState()).isEqualTo(CHECK_VIOLATION);
        assertThat(serverError(negativeWithoutKind).getConstraint())
                .isEqualTo("chk_payroll_credit_statutory_amounts_non_negative");
    }

    /**
     * What a posted correction points at stays: the attendance decision it was posted for, the header its credit was
     * posted under, and the original its credit corrects (all RESTRICT). Each delete is rolled back.
     */
    @Test
    void whatAPostedCorrectionPointsAt_cantBeDeleted() {
        Posted p = post();

        Throwable approval = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(
                "DELETE FROM attendance_approval WHERE id = ?", p.approvalId())));
        assertThat(approval).as("the decision").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(approval).getSQLState()).isIn(RESTRICTED_DELETE);
        assertThat(serverError(approval).getConstraint()).isEqualTo("payroll_correction_attendance_approval_id_fkey");

        Throwable header = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(
                "DELETE FROM payroll_correction WHERE id = ?", p.header().getId())));
        assertThat(header).as("the header").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(header).getSQLState()).isIn(RESTRICTED_DELETE);
        assertThat(serverError(header).getConstraint()).isEqualTo("payroll_credit_payroll_correction_id_fkey");

        Throwable original = catchThrowable(() -> inRolledBackTransaction(() -> jdbc.update(
                "DELETE FROM payroll_credit WHERE id = ?", p.original().getId())));
        assertThat(original).as("the original credit").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(serverError(original).getSQLState()).isIn(RESTRICTED_DELETE);

        assertThat(fx.credits(p.assignment().applicationId())).as("nothing was deleted").hasSize(2);
        assertThat(headers.findByAttendanceApprovalId(p.approvalId())).isPresent();
    }

    // ============================================================================================= helpers

    /** A Daily assignment in October 2026 with nothing recorded yet. */
    private Assignment anAssignment() {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, null, false);
    }

    /**
     * Posts a correction of a worked 1 Oct as the correction engine would: the real credit writer credits the day (one
     * DAY credit, released at once), an approved NORMAL_DAY decision is recorded, its self-approved header is saved,
     * and a correction of the DAY credit is saved with an arrears line on one of the original's wallet components and
     * a correction line on one of its statutory rows: ₹87.50 less gross and ₹10.50 less statutory.
     */
    private Posted post() {
        Assignment a = anAssignment();
        UUID attendanceId = fx.present(a, OCT_1, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, OCT_1, attendanceId, SHIFT_START, SHIFT_END))).isEqualTo(1);
        List<CreditRow> rows = fx.credits(a.applicationId());
        assertThat(rows).as("one DAY credit for 1 Oct").singleElement().extracting(CreditRow::type).isEqualTo("DAY");
        PayrollCredit original = credits.findById(rows.get(0).id()).orElseThrow();
        PayrollCreditEarning component = earnings.findByPayrollCreditIdIn(List.of(original.getId())).stream()
                .filter(line -> line.getGoesTo() == PayDestination.WALLET).findFirst().orElseThrow();
        List<PayrollCreditStatutory> statutoryRows = statutory.findByPayrollCreditIdIn(List.of(original.getId()));
        assertThat(statutoryRows).as("the engine wrote the day's statutory lines").isNotEmpty();
        PayrollCreditStatutory row = statutoryRows.get(0);

        UUID approvalId = fx.decidedDecision(attendanceId, "NORMAL_DAY", true);
        PayrollCorrection header = headers.saveAndFlush(PayrollCorrection.forAttendance(approvalId, a.applicationId(),
                OCT_1, REASON, fx.adminId(), fx.adminId(), true, FINGERPRINT));
        boolean workerPays = row.getPaidBy() == PaidBy.WORKER;
        PayrollCredit correction = credits.saveAndFlush(PayrollCredit.correction(original, header.getId(), OCTOBER,
                amounts("-87.5", workerPays ? "-10.5" : "0", workerPays ? "0" : "-10.5"),
                "{\"test\":\"correction\"}", false, false, POSTED_AT));
        PayrollCreditEarning arrears = earnings.saveAndFlush(PayrollCreditEarning.arrears(correction.getId(),
                component.getPayComponentId(), component.getSection(), component.isInsidePayRate(),
                component.isExtraPayPart(), component.getGoesTo(), new BigDecimal("-87.5")));
        PayrollCreditStatutory statutoryLine = statutory.saveAndFlush(PayrollCreditStatutory.correction(
                correction.getId(), row.getStatutoryComponentId(), row.getStatutoryComponentRateId(), row.getPaidBy(),
                new BigDecimal("-87.5"), new BigDecimal("-10.5"), null));
        return new Posted(a, attendanceId, original, approvalId, header, correction, arrears, statutoryLine);
    }

    /** A correction's changes: gross and the two statutory totals; nothing paid into funds, no top-up change. */
    private static PayrollCredit.CorrectionAmounts amounts(String gross, String workerStatutory,
                                                           String companyStatutory) {
        return new PayrollCredit.CorrectionAmounts(new BigDecimal(gross), new BigDecimal(workerStatutory),
                new BigDecimal(companyStatutory), BigDecimal.ZERO, BigDecimal.ZERO, false);
    }

    /** A second original of the same day and type as {@code original}, which the sweep would never make. */
    private static PayrollCredit.Draft sameDayAgain(PayrollCredit original) {
        return new PayrollCredit.Draft(original.getVacancyApplicationId(), original.getWorkerId(),
                original.getCompanyId(), original.getAttendanceId(), original.getCreditDate(),
                original.getPayrollYearMonth(), original.getCreditType(), original.isTrial(),
                original.getVacancyPayStructureId(), original.getPayStructureVersionId(),
                original.getMinimumWageRateId(), "{}", original.getGrossAmount(), original.getWorkerStatutoryTotal(),
                original.getCompanyStatutoryTotal(), original.getFundTotal(), original.getTotalDeductionsApplied(),
                original.getMinWageTopUp(), original.isBelowMinimumWage(), original.getOvertimeMinutes(),
                original.getVacancyType(), false, false, false, POSTED_AT);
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
