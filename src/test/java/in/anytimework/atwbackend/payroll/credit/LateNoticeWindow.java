package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryChangeResult;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryProposal;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * One test's private week of statutory law, for the late-notice arrears integration tests (payroll redesign step 2a-3,
 * plan §18 AS-22, AT). The statutory law is ONE global law that every test in {@code atw_test} shares, and a saved
 * version is permanent (only a future one can be cancelled), so a test that saves a late notice must keep it from
 * touching anything but its own credits, and must take it away again afterwards:
 *
 * <ol>
 *   <li>{@link #open()} picks a week W = [X, X + 7 days), X a Monday from February to June 2026 (after the seeds'
 *       01-Jan-2026, long before today), in which {@code atw_test} has no credit at all and no live ESIC version
 *       starts; it remembers the ESIC version in force on X.</li>
 *   <li>{@link #bound()} saves that law unchanged from X + 7 as a late notice (past dates need the option; a version
 *       that changes nothing only warns), so a notice saved from X afterwards ({@link #saveNotice}) covers W only. Its
 *       pass changes nothing ("only names or report fields changed") and finishes at once; {@link #bound()} waits for
 *       it, so it never compares itself with the notice saved after it.</li>
 *   <li>Every save publishes the notice's pass to the after-commit listener ({@code LateNoticeArrearsListener}, id
 *       {@value #LISTENER_ID}): {@link #awaitPass} waits until Spring Modulith attempted it (COMPLETED or FAILED)
 *       before a test asserts, and {@link #close()} waits again before it deletes.</li>
 *   <li>{@link #close()} (from {@code @AfterEach}, also when the test failed) deletes, with plain SQL in foreign-key
 *       order, everything that points at the versions the test saved: the {@code ARREARS_NOT_AUTOMATIC} anomalies, the
 *       arrears credits of their LATE_NOTICE headers and any credit priced under their rate rows (with their lines and
 *       anomalies, corrections first), the headers, the notices' {@code payroll_late_notice_arrears} rows, their
 *       publications, then the versions' rate rows and the versions. Then it checks that the ESIC version in force on X
 *       is the one {@link #open()} found again. No statutory version is left behind.</li>
 * </ol>
 *
 * <p>Not a Spring bean, like {@link CreditTestFixture}: a test class builds one per test from its
 * {@link ApplicationContext}. It works only on the ESIC category (Example 9: Employee ESIC 0.75% to 1%).</p>
 */
final class LateNoticeWindow {

    /** {@code LateNoticeArrearsListener.ID} (package-private there): a pass's {@code event_publication.listener_id}. */
    static final String LISTENER_ID = "payroll.late-notice-arrears";
    /** The category every window works on (seeded by V68). */
    static final String CATEGORY_CODE = "ESIC";
    /** The worker's ESIC row: the one Example 9's notice raises. */
    static final String EMPLOYEE_ESIC = "Employee ESIC";
    /** The company's ESIC row. */
    static final String EMPLOYER_ESIC = "Employer ESIC";
    /** The seed's Employee ESIC rate, which the tests' texts and amounts start from. */
    static final BigDecimal OLD_EMPLOYEE_ESIC_RATE = new BigDecimal("0.75");
    /** The window's length in days: one week, so a vacancy's Sunday week-off is in it. */
    static final int DAYS = 7;

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** The first and the last Monday {@link #open()} tries. */
    private static final LocalDate FIRST_MONDAY = LocalDate.of(2026, 2, 2);
    private static final LocalDate LAST_MONDAY = LocalDate.of(2026, 6, 22);
    private static final String BOUND_REASON = "Integration test: bounds the late notice to its week";
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final String ON_THEIR_WAY = "status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')";
    private static final String ATTEMPTED = "status IN ('COMPLETED', 'FAILED')";

    private final JdbcTemplate jdbc;
    private final StatutoryService statutory;
    /** The versions the test saved, oldest first; {@link #close()} deletes them. */
    private final List<UUID> saved = new ArrayList<>();

    private LocalDate from;
    private UUID categoryId;
    private String categoryName;
    private StatutoryVersionView inForce;

    LateNoticeWindow(ApplicationContext context) {
        this.jdbc = context.getBean(JdbcTemplate.class);
        this.statutory = context.getBean(StatutoryService.class);
    }

    // ============================================================================================== the window

    /**
     * Picks the window (step 1 of the class Javadoc) and returns X, its Monday.
     *
     * @throws IllegalStateException when no week from February to June 2026 is free
     */
    LocalDate open() {
        StatutoryCategoryView category = category(FIRST_MONDAY);
        categoryId = category.id();
        categoryName = category.name();
        for (LocalDate monday = FIRST_MONDAY; !monday.isAfter(LAST_MONDAY); monday = monday.plusWeeks(1)) {
            LocalDate after = monday.plusDays(DAYS);
            boolean noCredit = count("SELECT count(*) FROM payroll_credit WHERE credit_date >= ? AND credit_date < ?",
                    monday, after) == 0;
            boolean noVersion = count("SELECT count(*) FROM statutory_category_version WHERE statutory_category_id = ? "
                    + "AND status = 'ACTIVE' AND effective_from >= ? AND effective_from <= ?", categoryId, monday,
                    after) == 0;
            if (noCredit && noVersion) {
                from = monday;
                inForce = category(monday).inForce();
                assertThat(inForce).as("an %s version in force on %s", CATEGORY_CODE, monday).isNotNull();
                assertThat(row(EMPLOYEE_ESIC).ratePercent()).as("Employee ESIC's rate in force on %s (the seed's)",
                        monday).isEqualByComparingTo(OLD_EMPLOYEE_ESIC_RATE);
                return monday;
            }
        }
        throw new IllegalStateException("No week from " + FIRST_MONDAY + " to " + LAST_MONDAY + " is free of credits "
                + "and of " + CATEGORY_CODE + " versions in atw_test");
    }

    /** X: the window's first day, a Monday, and the date of the notice a test saves. */
    LocalDate from() {
        return from;
    }

    /** X + 7: the first day after the window, the bounding version's date. */
    LocalDate end() {
        return from.plusDays(DAYS);
    }

    /** The category's name, as the arrears texts write it. */
    String categoryName() {
        return categoryName;
    }

    /** The statutory component of one row of the law in force on X, by its name. */
    UUID componentId(String rowName) {
        return row(rowName).componentId();
    }

    /** The rows of the law in force on X, as a proposal lists them (every row of the category, unchanged). */
    List<StatutorySnapshot.Row> rows() {
        return inForce.rows().stream()
                .map(r -> new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                        r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding()))
                .toList();
    }

    /** The rows with the one called {@code name} changed by {@code edit}. */
    static List<StatutorySnapshot.Row> change(List<StatutorySnapshot.Row> rows, String name,
                                              UnaryOperator<StatutorySnapshot.Row> edit) {
        List<StatutorySnapshot.Row> result = new ArrayList<>();
        for (StatutorySnapshot.Row r : rows) {
            result.add(r.name().equals(name) ? edit.apply(r) : r);
        }
        return result;
    }

    /** The row at another rate. */
    static StatutorySnapshot.Row rate(StatutorySnapshot.Row r, String ratePercent) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                new BigDecimal(ratePercent), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    /** The row with a monthly wage ceiling. */
    static StatutorySnapshot.Row ceiling(StatutorySnapshot.Row r, String wageCeiling) {
        return new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                r.ratePercent(), new BigDecimal(wageCeiling), r.stopAtAge(), r.moveToComponentId(), r.rounding());
    }

    // ================================================================================================= saving

    /**
     * Step 2 of the class Javadoc: saves the law in force on X, unchanged, from X + 7 as a late notice, and waits for
     * its pass, which finishes it at once.
     */
    StatutoryChangeResult bound() {
        StatutoryChangeResult result = save(new StatutoryProposal(end(), true, BOUND_REASON, snapshot(rows())));
        UUID id = result.version().id();
        assertThat(awaitPass(id)).as("the bounding version's pass").isEqualTo("COMPLETED");
        assertThat(arrearsRow(id)).as("the bounding version changes nothing, so its pass finishes it at once")
                .hasValueSatisfying(row -> assertThat(row.status()).isEqualTo("DONE"));
        return result;
    }

    /**
     * Saves a late notice from X with these rows (and the category's other fields as they are in force), through the
     * real save. Doesn't wait for its pass ({@link #awaitPass}).
     */
    StatutoryChangeResult saveNotice(List<StatutorySnapshot.Row> rows, String reason) {
        return save(new StatutoryProposal(from, true, reason, snapshot(rows)));
    }

    private StatutoryChangeResult save(StatutoryProposal proposal) {
        StatutoryChangeResult result = statutory.changeFromDate(categoryId, proposal);
        saved.add(result.version().id());
        return result;
    }

    private StatutorySnapshot snapshot(List<StatutorySnapshot.Row> rows) {
        return new StatutorySnapshot(inForce.categoryActive(), inForce.eligibilityRule(), inForce.wageLimit(),
                inForce.eligibilityPeriod(), inForce.applyFiftyPercentRule(), rows);
    }

    // =========================================================================================== the listener

    /**
     * Waits (up to 60 seconds) until the listener attempted the pass the save of {@code versionId} published, and
     * returns the publication's status: {@code COMPLETED}, or {@code FAILED} when the pass itself threw.
     */
    String awaitPass(UUID versionId) {
        await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() ->
                publications(versionId, ATTEMPTED) > 0 && publications(versionId, ON_THEIR_WAY) == 0);
        List<String> statuses = jdbc.queryForList("SELECT status FROM event_publication WHERE listener_id = ? "
                + "AND serialized_event LIKE ?", String.class, LISTENER_ID, "%" + versionId + "%");
        assertThat(statuses).as("the one pass the save of %s published", versionId).hasSize(1);
        return statuses.get(0);
    }

    /** Waits (up to 60 seconds) until no pass of a version the test saved is still on its way. */
    void awaitPasses() {
        for (UUID id : List.copyOf(saved)) {
            await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100))
                    .until(() -> publications(id, ON_THEIR_WAY) == 0);
        }
    }

    private int publications(UUID versionId, String statusCondition) {
        return count("SELECT count(*) FROM event_publication WHERE listener_id = ? AND " + statusCondition
                + " AND serialized_event LIKE ?", LISTENER_ID, "%" + versionId + "%");
    }

    // ================================================================================================ reading

    /**
     * A notice's {@code payroll_late_notice_arrears} row, read with plain SQL.
     *
     * @param status             PENDING, DONE or NOT_AUTOMATIC
     * @param notAutomaticReason why a NOT_AUTOMATIC notice gets no arrears
     * @param lastSummary        what the last pass did
     */
    record ArrearsRow(String status, String notAutomaticReason, String lastSummary, OffsetDateTime lastRunAt,
                      OffsetDateTime completedAt) {
    }

    /** One arrears header ({@code payroll_correction} with source LATE_NOTICE), read with plain SQL. */
    record ArrearsHeader(UUID id, String source, UUID versionId, UUID attendanceApprovalId, UUID assignmentId,
                         LocalDate date, String reason, String changeSummary, UUID requestedByAdminId,
                         UUID approvedByAdminId, boolean selfApproved, String fingerprint) {
    }

    /** The notice's row; empty when payroll never looked at it. */
    Optional<ArrearsRow> arrearsRow(UUID versionId) {
        return jdbc.query("SELECT status, not_automatic_reason, last_summary, last_run_at, completed_at "
                        + "FROM payroll_late_notice_arrears WHERE statutory_category_version_id = ?",
                (rs, rowNum) -> new ArrearsRow(rs.getString("status"), rs.getString("not_automatic_reason"),
                        rs.getString("last_summary"), rs.getObject("last_run_at", OffsetDateTime.class),
                        rs.getObject("completed_at", OffsetDateTime.class)), versionId)
                .stream().findFirst();
    }

    /** Puts a finished notice back to PENDING (the state a pass that failed a day leaves), so a pass runs it again. */
    void reopen(UUID versionId) {
        assertThat(jdbc.update("UPDATE payroll_late_notice_arrears SET status = 'PENDING', completed_at = NULL, "
                + "not_automatic_reason = NULL WHERE statutory_category_version_id = ?", versionId))
                .as("the notice's row").isEqualTo(1);
    }

    /** The arrears headers the notice posted, by assignment and day. */
    List<ArrearsHeader> headers(UUID versionId) {
        return jdbc.query("SELECT id, source, statutory_category_version_id, attendance_approval_id, "
                        + "vacancy_application_id, credit_date, reason, change_summary, requested_by_admin_id, "
                        + "approved_by_admin_id, self_approved, fingerprint FROM payroll_correction "
                        + "WHERE statutory_category_version_id = ? ORDER BY vacancy_application_id, credit_date",
                (rs, rowNum) -> new ArrearsHeader(rs.getObject("id", UUID.class), rs.getString("source"),
                        rs.getObject("statutory_category_version_id", UUID.class),
                        rs.getObject("attendance_approval_id", UUID.class),
                        rs.getObject("vacancy_application_id", UUID.class),
                        rs.getObject("credit_date", LocalDate.class), rs.getString("reason"),
                        rs.getString("change_summary"), rs.getObject("requested_by_admin_id", UUID.class),
                        rs.getObject("approved_by_admin_id", UUID.class), rs.getBoolean("self_approved"),
                        rs.getString("fingerprint")), versionId);
    }

    /** The rate row of one row of a saved version, by the row's name. */
    UUID rateId(UUID versionId, String rowName) {
        return jdbc.queryForObject("SELECT id FROM statutory_component_rate WHERE statutory_category_version_id = ? "
                + "AND name = ?", UUID.class, versionId, rowName);
    }

    /** The day (in India) a version was saved: the date an arrears line's note names. */
    LocalDate savedOn(UUID versionId) {
        OffsetDateTime createdAt = jdbc.queryForObject("SELECT created_at FROM statutory_category_version WHERE id = ?",
                OffsetDateTime.class, versionId);
        assertThat(createdAt).isNotNull();
        return createdAt.atZoneSameInstant(IST).toLocalDate();
    }

    /** The ESIC version a credit's snapshot says the day is priced under ({@code statutoryVersions}). */
    UUID versionInSnapshot(UUID creditId) {
        List<String> found = jdbc.queryForList("SELECT v ->> 'versionId' FROM payroll_credit c "
                + "CROSS JOIN LATERAL jsonb_array_elements(c.settings_snapshot -> 'statutoryVersions') v "
                + "WHERE c.id = ? AND v ->> 'categoryId' = ?", String.class, creditId, categoryId.toString());
        assertThat(found).as("the %s version in the snapshot of credit %s", CATEGORY_CODE, creditId).hasSize(1);
        return UUID.fromString(found.get(0));
    }

    /**
     * The live late notices the nightly step would run (no row yet, or PENDING), oldest saved first. Any test class may
     * save a late notice, so a test that counts what the nightly step runs checks this first.
     */
    List<UUID> waitingLateNotices() {
        return jdbc.queryForList("SELECT v.id FROM statutory_category_version v "
                + "LEFT JOIN payroll_late_notice_arrears r ON r.statutory_category_version_id = v.id "
                + "WHERE v.late_notice AND v.status = 'ACTIVE' AND (r.status IS NULL OR r.status = 'PENDING') "
                + "ORDER BY v.created_at", UUID.class);
    }

    // ================================================================================================ closing

    /**
     * Step 4 of the class Javadoc. Safe to call when the test saved nothing or never opened the window. When a pass is
     * still on its way after the wait, the rows are deleted anyway and the wait's failure is rethrown afterwards.
     */
    void close() {
        List<UUID> versions = List.copyOf(saved);
        saved.clear();
        if (!versions.isEmpty()) {
            RuntimeException waitFailure = null;
            try {
                for (UUID id : versions) {
                    await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100))
                            .until(() -> publications(id, ON_THEIR_WAY) == 0);
                }
            } catch (RuntimeException e) {
                waitFailure = e;
            }
            deleteEverythingReferencing(versions);
            if (waitFailure != null) {
                throw waitFailure;
            }
        }
        if (from != null && inForce != null) {
            StatutoryVersionView now = category(from).inForce();
            assertThat(now).as("an %s version in force on %s after the clean-up", CATEGORY_CODE, from).isNotNull();
            assertThat(now.id()).as("the %s law in force on %s is the one before the test again", CATEGORY_CODE, from)
                    .isEqualTo(inForce.id());
            assertThat(count("SELECT count(*) FROM statutory_category_version WHERE statutory_category_id = ? "
                    + "AND status = 'ACTIVE' AND effective_from >= ? AND effective_from <= ?", categoryId, from, end()))
                    .as("no live %s version left in the window", CATEGORY_CODE).isZero();
        }
    }

    private void deleteEverythingReferencing(List<UUID> versions) {
        String in = placeholders(versions.size());
        Object[] versionIds = versions.toArray();
        // The credits to delete: the arrears credits of the notices' headers, every credit with a line on one of the
        // versions' rate rows, and the corrections of those (a correction points at its original, ON DELETE RESTRICT).
        Set<UUID> credits = new LinkedHashSet<>(jdbc.queryForList("SELECT c.id FROM payroll_credit c "
                + "JOIN payroll_correction h ON h.id = c.payroll_correction_id "
                + "WHERE h.statutory_category_version_id IN " + in, UUID.class, versionIds));
        credits.addAll(jdbc.queryForList("SELECT DISTINCT s.payroll_credit_id FROM payroll_credit_statutory s "
                + "JOIN statutory_component_rate r ON r.id = s.statutory_component_rate_id "
                + "WHERE r.statutory_category_version_id IN " + in, UUID.class, versionIds));
        if (!credits.isEmpty()) {
            credits.addAll(jdbc.queryForList("SELECT id FROM payroll_credit WHERE corrects_credit_id IN "
                    + placeholders(credits.size()), UUID.class, credits.toArray()));
        }
        jdbc.update("DELETE FROM payroll_anomaly WHERE statutory_category_version_id IN " + in, versionIds);
        if (!credits.isEmpty()) {
            String c = placeholders(credits.size());
            Object[] creditIds = credits.toArray();
            jdbc.update("DELETE FROM payroll_anomaly WHERE payroll_credit_id IN " + c, creditIds);
            jdbc.update("DELETE FROM payroll_credit_earning WHERE payroll_credit_id IN " + c, creditIds);
            jdbc.update("DELETE FROM payroll_credit_statutory WHERE payroll_credit_id IN " + c, creditIds);
            jdbc.update("DELETE FROM payroll_credit_deduction WHERE payroll_credit_id IN " + c, creditIds);
            jdbc.update("DELETE FROM payroll_credit WHERE credit_type = 'CORRECTION' AND id IN " + c, creditIds);
            jdbc.update("DELETE FROM payroll_credit WHERE id IN " + c, creditIds);
        }
        jdbc.update("DELETE FROM payroll_correction WHERE statutory_category_version_id IN " + in, versionIds);
        jdbc.update("DELETE FROM payroll_late_notice_arrears WHERE statutory_category_version_id IN " + in, versionIds);
        for (UUID id : versions) {
            jdbc.update("DELETE FROM event_publication WHERE listener_id = ? AND serialized_event LIKE ?", LISTENER_ID,
                    "%" + id + "%");
        }
        jdbc.update("DELETE FROM statutory_component_rate WHERE statutory_category_version_id IN " + in, versionIds);
        jdbc.update("DELETE FROM statutory_category_version WHERE id IN " + in, versionIds);
    }

    // ================================================================================================ helpers

    private StatutoryCategoryView category(LocalDate asOf) {
        return statutory.listCategories(asOf).stream()
                .filter(c -> CATEGORY_CODE.equals(c.code()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No " + CATEGORY_CODE + " category (V68 seeds it)"));
    }

    private StatutoryRowView row(String name) {
        return inForce.rows().stream()
                .filter(r -> name.equals(r.name()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No row \"" + name + "\" in the " + CATEGORY_CODE
                        + " version in force on " + from));
    }

    private int count(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }

    private static String placeholders(int n) {
        return "(" + String.join(", ", Collections.nCopies(n, "?")) + ")";
    }
}
