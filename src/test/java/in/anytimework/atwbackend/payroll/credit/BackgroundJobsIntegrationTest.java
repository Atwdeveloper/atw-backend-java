package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.CreditPublications;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalView;
import in.anytimework.atwbackend.attendance.application.AttendanceDetailView;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationRepository;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PublishedOvertimeVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.PublishedOvertimeVacancyLookup.OvertimeVacancy;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingPreviewView;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingService;
import in.anytimework.atwbackend.payroll.settings.application.ScheduleSettingChangeCommand;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.IST;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The background jobs' building blocks against the real {@code atw_test} database (payroll redesign step 1h-4): the
 * billing-day approval, the hourly forgotten check-out flag on a running assignment, the silent leave approval, the
 * queries behind their work lists, and the reads behind the Payroll Settings overtime warning. Data comes from
 * {@link CreditTestFixture} (a fully past October 2026), and each test deletes its own rows.
 *
 * <p>The jobs' whole runs ({@code AttendanceJobs#runNightly}, {@code #flagClosedCheckOuts}) are unit-tested instead:
 * they act on every row of the shared database (the nightly Salary release step, payroll redesign step 1i, is driven
 * with a fixed clock and its other steps mocked in attendance's {@code NightlySalaryReleaseIntegrationTest}). Two
 * building blocks here take a date rather than ids (the billing-day approval and the silent leave approval). They are
 * called with an October 2026 date, and each test first asserts that only its own rows are pending up to that date:
 * should another test class ever leave a pending row there, the test fails instead of deciding that row.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BackgroundJobsIntegrationTest {

    /** A Monday. */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    private static final String REASON = "Background jobs integration test";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private ManualAttendanceService manualAttendance;
    @Autowired
    private AttendanceApprovalService approvals;
    @Autowired
    private AttendanceApprovalRepository approvalRepository;
    @Autowired
    private AttendanceRepository attendances;
    @Autowired
    private AttendanceService attendanceService;
    @Autowired
    private LeaveApplicationService leaveService;
    @Autowired
    private LeaveApplicationRepository leaveApplications;
    @Autowired
    private PayrollSettingService settingService;
    @Autowired
    private PublishedOvertimeVacancyLookup overtimeVacancies;
    @Autowired
    private VacancyPayTermsService payTerms;
    @Autowired
    private JsonMapper json;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    /**
     * A second active Super Admin: with one, the fixture admin's manual entries wait for a decision instead of being
     * self-approved at entry (MS §7.4). Nobody decides them here but the system.
     */
    private UUID otherAdminId;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        String unique = UUID.randomUUID().toString().substring(0, 8);
        otherAdminId = adminUsers.save(new AdminUser("jobs-it-" + unique, "jobs-it-" + unique + "@example.com",
                passwordEncoder.encode("Whatever@123"), "Jobs IT Other Admin", null, true, false)).getId();
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        try {
            if (fx != null) {
                fx.deleteMasterData();
            }
        } finally {
            if (otherAdminId != null) {
                jdbc.update("DELETE FROM admin_user WHERE id = ?", otherAdminId);
            }
        }
    }

    // =================================================================================== billing day (plan §18 AL-7)

    /**
     * A manual entry nobody decided is approved by the system on billing day, though its maker is the only admin who
     * looked at it (maker-checker is about people), and the day is then credited by its own event, as after an admin's
     * approval (AP-4).
     */
    @Test
    void billingDayApproval_approvesAPendingEntryAsTheSystem_andItsEventCreditsTheDay() {
        Assignment a = dailyAssignment(OCT_31, false);
        AttendanceDetailView day = manualAttendance.recordManualAttendance(a.applicationId(), OCT_5,
                instant(OCT_5, SHIFT_START), instant(OCT_5, SHIFT_END), fx.adminId());
        UUID entryId = decision(day, ApprovalSubject.MANUAL_ENTRY).id();
        assertThat(approvalRepository.findPendingIdsOnDaysBefore(OCT_6))
                .as("only this test's requests are pending before 6 Oct 2026, so the system decides nothing else")
                .containsExactlyInAnyOrderElementsOf(pendingRequests(a.applicationId()))
                .contains(entryId);
        assertThat(approvalRepository.findPendingIdsOnDaysBefore(OCT_5)).as("only days BEFORE the date")
                .doesNotContain(entryId);

        AttendanceApprovalService.SystemApprovals result = approvals.systemApprovePending(OCT_6);

        assertThat(result.approved()).isPositive();
        Map<String, Object> decided = jdbc.queryForMap(
                "SELECT status, decided_by_admin_id, decided_at FROM attendance_approval WHERE id = ?", entryId);
        assertThat(decided.get("status")).isEqualTo("SYSTEM_APPROVED");
        assertThat(decided.get("decided_by_admin_id")).isNull();
        assertThat(decided.get("decided_at")).isNotNull();
        assertThat(approvalRepository.findPendingIdsOnDaysBefore(OCT_6)).doesNotContain(entryId);
        CreditPublications.awaitAttempted(jdbc, a.applicationId());
        assertThat(fx.credits(a.applicationId())).as("Daily pay is Released as soon as it is credited (step 1i)")
                .extracting(CreditRow::date, CreditRow::type, CreditRow::status, CreditRow::releaseKind)
                .containsExactly(tuple(OCT_5, "DAY", "RELEASED", "AT_ONCE"));
    }

    // =========================================================================== the hourly job (plan §18 AJ-13)

    /**
     * A running assignment's open day whose check-out closed long ago (22:00 that night: 18:00 plus the 4-hour cut-off)
     * is flagged as a forgotten check-out, pre-filled at the shift end and waiting for an approver; then it is no longer
     * open, so the job's work list drops it and a repeat flags nothing.
     */
    @Test
    void hourlyJob_flagsARunningAssignmentsOpenDay_atTheShiftEnd_once() {
        Assignment a = dailyAssignment(OCT_31, false);
        UUID dayId = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at) VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?)",
                dayId, a.applicationId(), OCT_5, ist(OCT_5, SHIFT_START));
        assertThat(attendances.findAssignmentIdsWithOpenDay()).contains(a.applicationId());

        assertThat(attendanceService.flagForgottenCheckouts(a.applicationId())).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT check_out_at FROM attendance WHERE id = ?", OffsetDateTime.class,
                dayId).toInstant()).as("pre-filled at the shift end").isEqualTo(instant(OCT_5, SHIFT_END));
        assertThat(jdbc.queryForObject("SELECT check_out_prefilled FROM attendance WHERE id = ?", Boolean.class,
                dayId)).isTrue();
        assertThat(jdbc.queryForList("SELECT status FROM attendance_approval WHERE attendance_id = ? "
                + "AND subject = 'FORGOTTEN_CHECKOUT' AND requested_by_admin_id IS NULL", String.class, dayId))
                .containsExactly("PENDING");
        assertThat(attendances.findAssignmentIdsWithOpenDay()).doesNotContain(a.applicationId());
        assertThat(attendanceService.flagForgottenCheckouts(a.applicationId())).as("a repeat flags nothing").isZero();
    }

    // ===================================================================== silent leave approval (spec §7.6)

    @Test
    void silentLeaveApproval_approvesAPendingApplicationWhoseDayHasPassed() {
        Assignment a = dailyAssignment(OCT_31, false);
        UUID leaveId = UUID.randomUUID();
        jdbc.update("INSERT INTO leave_application (id, vacancy_application_id, leave_date, applied_at, status) "
                + "VALUES (?, ?, ?, ?, 'PENDING')", leaveId, a.applicationId(), OCT_6, ist(OCT_1, SHIFT_START));
        assertThat(leaveApplications.findPendingIdsDatedOnOrBefore(OCT_6))
                .as("only this test's application is pending up to 6 Oct 2026, so nothing else is approved")
                .containsExactly(leaveId);
        assertThat(leaveApplications.findPendingIdsDatedOnOrBefore(OCT_5)).doesNotContain(leaveId);

        assertThat(leaveService.resolveSilentApprovals(OCT_6)).isPositive();

        assertThat(jdbc.queryForObject("SELECT status FROM leave_application WHERE id = ?", String.class, leaveId))
                .isEqualTo("SILENTLY_APPROVED");
        assertThat(leaveApplications.findPendingIdsDatedOnOrBefore(OCT_6)).doesNotContain(leaveId);
    }

    // ============================================== the Payroll Settings overtime warning (plan §18 AO-Q2 reverse)

    /**
     * The warning's reads: the published overtime vacancies still running (from the vacancy module), and their "starts
     * after" hours in force (from the pay terms, the first period for a date before the terms start). Then an earliest
     * check-in raised from 2 to 10 hours warns about this test's vacancy, and a lower one doesn't.
     *
     * <p>The vacancy gets a long 06:00-20:00 shift, which only that change touches: the next shift's check-in then
     * opens at 20:00, so no check-out is taken after the shift end and overtime starting 1 hour after it can't be
     * recorded. A 09:00-18:00 shift (every other fixture's) keeps its 4 hours (the next check-in opens at 23:00), so
     * other published vacancies left in the shared database aren't named and this one always is (the warning names
     * ten at most, in code order). The change is dated two days ahead, so a run across midnight still schedules it in
     * the future.</p>
     */
    @Test
    void settingsWarning_readsThePublishedOvertimeVacanciesAndTheirHours_andWarnsOnlyWhenTheWindowShrinks() {
        LocalDate today = LocalDate.now(IST);
        LocalDate from = today.plusDays(2);
        LocalTime start = LocalTime.of(6, 0);
        LocalTime end = LocalTime.of(20, 0);
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, DAILY_RATE, OCT_1,
                today.plusDays(60), true, null, null, false);
        jdbc.update("UPDATE vacancy SET shift_start_time = ?, shift_end_time = ? WHERE id = ?", asStored(start),
                asStored(end), a.vacancyId());
        String code = jdbc.queryForObject("SELECT vacancy_code FROM vacancy WHERE id = ?", String.class, a.vacancyId());

        assertThat(overtimeVacancies.findPublishedWithOvertimeRunningOnOrAfter(from))
                .contains(new OvertimeVacancy(a.vacancyId(), code, start, end));
        assertThat(overtimeVacancies.findPublishedWithOvertimeRunningOnOrAfter(today.plusDays(61)))
                .extracting(OvertimeVacancy::vacancyId).as("ended by then").doesNotContain(a.vacancyId());
        assertThat(payTerms.overtimeStartsAfterHours(List.of(a.vacancyId()), from))
                .containsEntry(a.vacancyId(), 1);
        assertThat(payTerms.overtimeStartsAfterHours(List.of(a.vacancyId()), OCT_1.minusDays(10)))
                .as("before its terms start: its first period's").containsEntry(a.vacancyId(), 1);

        PayrollSettingPreviewView shrinks = settingService.preview(
                change(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, "10", from));
        PayrollSettingPreviewView widens = settingService.preview(
                change(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, "1", from));

        assertThat(shrinks.warnings()).singleElement().asString()
                .startsWith("From the " + PayText.date(from.minusDays(1)) + " shift, no overtime could be recorded on ")
                .contains(code + " (starts after 1 h; no check-out after the shift end)");
        assertThat(widens.warnings()).isEmpty();
    }

    // ======================================================================================================= helpers

    private Assignment dailyAssignment(LocalDate end, boolean overtimeAllowed) {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, DAILY_RATE, OCT_1, end, overtimeAllowed,
                null, null, false);
    }

    /**
     * A time of day as Hibernate stores it in a {@code time} column ({@code hibernate.jdbc.time_zone=UTC}): the IST time
     * moved to UTC, so 09:00 is stored as 03:30.
     */
    private static LocalTime asStored(LocalTime ist) {
        return ist.atDate(LocalDate.EPOCH).atZone(IST).withZoneSameInstant(ZoneOffset.UTC).toLocalTime();
    }

    /** {@code time} IST on {@code date}, as the {@code timestamptz} columns take it. */
    private static OffsetDateTime ist(LocalDate date, LocalTime time) {
        return OffsetDateTime.ofInstant(instant(date, time), IST);
    }

    /** Every pending request on the days of one assignment. */
    private List<UUID> pendingRequests(UUID vacancyApplicationId) {
        return jdbc.queryForList("SELECT ap.id FROM attendance_approval ap JOIN attendance at ON at.id = ap.attendance_id "
                + "WHERE at.vacancy_application_id = ? AND ap.status = 'PENDING'", UUID.class, vacancyApplicationId);
    }

    private static AttendanceApprovalView decision(AttendanceDetailView day, ApprovalSubject subject) {
        return day.row().approvals().stream().filter(d -> d.subject() == subject).findFirst()
                .orElseThrow(() -> new AssertionError("No " + subject + " decision on the day"));
    }

    private ScheduleSettingChangeCommand change(PayrollSettingKey key, String value, LocalDate from) {
        return new ScheduleSettingChangeCommand(key, json.readTree(value), from, REASON);
    }
}
