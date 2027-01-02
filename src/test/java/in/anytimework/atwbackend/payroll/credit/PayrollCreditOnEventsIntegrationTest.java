package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.CreditPublications;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalView;
import in.anytimework.atwbackend.attendance.application.AttendanceDayFinalizedEvent;
import in.anytimework.atwbackend.attendance.application.AttendanceDetailView;
import in.anytimework.atwbackend.attendance.application.ManualAttendanceService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult;
import in.anytimework.atwbackend.attendance.jobs.application.SweepOutcome;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.instant;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * End-to-end tests of payroll redesign step 1h-3's credits on events (plan §18 AP-4): a day that becomes final is
 * credited in the background by the day-final event's listener, with no payroll sweep. The day is made final the way an
 * admin makes it final: a manual entry by one admin ({@link ManualAttendanceService}) decided by another
 * ({@link AttendanceApprovalService}; maker-checker, MS §7.4). The deciding transaction publishes an
 * {@link AttendanceDayFinalizedEvent}, which Spring Modulith stores in {@code event_publication} with that write;
 * after the commit the listener credits the day through the same routine as the sweep, in transactions of its own.
 *
 * <p><b>Waiting for the listener.</b> It runs asynchronously, after the deciding transaction commits. Each test waits
 * for its OWN assignment's publications to be attempted ({@link CreditPublications#awaitAttempted}) before it asserts
 * anything about credits, then checks what the listener left in the database: the credits per day, type, status and
 * payroll month, and how many publications exist and failed. Nothing depends on timing. The fixture's clean-up waits
 * the same way before it deletes anything, and deletes the test's publications too.</p>
 *
 * <p><b>Data.</b> {@link CreditTestFixture} creates each test's worker and Daily vacancy (₹1,000 a day, 09:00-18:00, an
 * unpaid one-hour lunch, Sunday off) through the real services and moves them into October 2026, a month long past, so
 * every shift has ended. The company never closes October, so every credit here is paid in it ({@code payroll_month},
 * plan §18 AP-2). The fixture's admin makes the entries; a second super-admin of this class decides them, and being
 * there is also what keeps each entry waiting (with nobody else able to approve, the maker's entry would be
 * self-approved at once). The company has no attendance settings of its own, so the defaults hold: overtime needs an
 * approval (Manual), week-off work doesn't (Auto).</p>
 *
 * <p>Not {@code @Transactional}: every write commits, as in production, and the listener reads committed rows.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PayrollCreditOnEventsIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(PayrollCreditOnEventsIntegrationTest.class);

    /** A Sunday: every test vacancy's week-off. */
    private static final LocalDate OCT_4 = LocalDate.of(2026, 10, 4);
    /** A Monday. */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    /** A Tuesday. */
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final LocalDate OCT_20 = LocalDate.of(2026, 10, 20);
    private static final LocalTime NINE_AM = LocalTime.of(9, 0);
    private static final LocalTime SIX_PM = LocalTime.of(18, 0);
    /**
     * Two hours past the 18:00 shift end: on an overtime vacancy the day records 120 overtime minutes (past the
     * 30-minute grace and the hour after which the seeded Overtime Pay starts), well before the day stops taking
     * check-outs.
     */
    private static final LocalTime EIGHT_PM = LocalTime.of(20, 0);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    private static final String REJECT_REASON = "Not agreed with the company";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private ManualAttendanceService manualAttendance;
    @Autowired
    private AttendanceApprovalService approvals;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private ApplicationEventPublisher events;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    /** The second admin, who decides the entries the fixture's admin makes. */
    private UUID approverId;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        approverId = adminUsers.save(new AdminUser("credit-events-it-" + unique(),
                "credit-events-it-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Credit Events IT Approver", null, true, false)).getId();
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
            if (approverId != null) {
                try {
                    jdbc.update("DELETE FROM admin_user WHERE id = ?", approverId);
                } catch (RuntimeException e) {
                    log.warn("Test clean-up left the approver admin {} behind: {}", approverId, e.getMessage());
                }
            }
        }
    }

    // ================================================================================================ (a) a final day

    /**
     * (a) A day made final - its manual entry approved by another admin - is credited by its event alone: one DAY
     * credit for the day, RELEASED at once (Daily pay), pointing at its attendance, paid in October and worth the whole
     * Daily pay rate. No sweep runs.
     */
    @Test
    void aDayMadeFinalIsCreditedByItsEvent_withoutTheSweep() {
        Assignment a = dailyAssignment(OCT_1, false);
        AttendanceDetailView day = enter(a, OCT_5, NINE_AM, SIX_PM);

        approve(decision(day, ApprovalSubject.MANUAL_ENTRY), null);
        awaitTheListener(a);

        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits)
                .extracting(CreditRow::date, CreditRow::type, CreditRow::status, CreditRow::attendanceId,
                        CreditRow::payrollMonth)
                .containsExactly(tuple(OCT_5, "DAY", "RELEASED", day.row().id(), OCT_1));
        assertThat(credits.get(0).trial()).isFalse();
        assertThat(money(fx.insidePayRateOf(credits.get(0).id()))).as("a whole shift earns the whole pay rate")
                .isEqualByComparingTo("1000.00");
        assertThat(publications(a)).as("one event: the approval's").isEqualTo(1);
        assertThat(failedPublications(a)).isZero();
    }

    // ===================================================================================== (b) a pending overtime

    /**
     * (b) A pending overtime decision holds only its own credit (plan §18 AJ-10, AL-3). Approving the entry makes the
     * day final, and its event credits the day at once without the overtime (AP-4). Approving the overtime, for fewer
     * minutes than recorded, publishes the day again, and payroll adds only the OVERTIME credit, for the minutes
     * approved; the day credit stays the row it was. On another day the overtime is rejected: that publishes too, and
     * adds nothing.
     */
    @Test
    void aPendingOvertimeHoldsOnlyItsOwnCredit_paidForTheMinutesApproved_andNotAtAllWhenRejected() {
        Assignment a = dailyAssignment(OCT_1, true);
        AttendanceDetailView monday = enter(a, OCT_5, NINE_AM, EIGHT_PM);
        AttendanceApprovalView mondayOvertime = decision(monday, ApprovalSubject.OVERTIME);
        assertThat(mondayOvertime.status()).as("overtime needs an approval (the default, Manual)")
                .isEqualTo(ApprovalStatus.PENDING);
        assertThat(mondayOvertime.requestedMinutes()).as("18:00 to 20:00").isEqualTo(120);

        approve(decision(monday, ApprovalSubject.MANUAL_ENTRY), null);
        awaitTheListener(a);

        List<CreditRow> dayOnly = fx.credits(a.applicationId());
        assertThat(dayOnly)
                .extracting(CreditRow::date, CreditRow::type, CreditRow::status, CreditRow::payrollMonth)
                .as("the day is credited now; its overtime waits for its decision")
                .containsExactly(tuple(OCT_5, "DAY", "RELEASED", OCT_1));

        // The day is credited, so its attendance is locked, but its overtime can still be decided (plan §18 AP-6).
        approve(mondayOvertime, 60);
        awaitTheListener(a);

        List<CreditRow> withOvertime = fx.credits(a.applicationId());
        assertThat(withOvertime)
                .extracting(CreditRow::date, CreditRow::type, CreditRow::status, CreditRow::payrollMonth)
                .containsExactly(tuple(OCT_5, "DAY", "RELEASED", OCT_1), tuple(OCT_5, "OVERTIME", "RELEASED", OCT_1));
        assertThat(withOvertime.get(0).id()).as("the day credit is the same row: never worked out again")
                .isEqualTo(dayOnly.get(0).id());
        CreditRow overtime = withOvertime.get(1);
        assertThat(overtime.overtimeMinutes()).as("the minutes approved, not the 120 recorded").isEqualTo(60);
        assertThat(overtime.attendanceId()).isEqualTo(monday.row().id());
        assertThat(overtime.gross()).isPositive();

        // Tuesday: the same kind of day, but its overtime is rejected.
        AttendanceDetailView tuesday = enter(a, OCT_6, NINE_AM, EIGHT_PM);
        approve(decision(tuesday, ApprovalSubject.MANUAL_ENTRY), null);
        reject(decision(tuesday, ApprovalSubject.OVERTIME));
        awaitTheListener(a);

        assertThat(fx.credits(a.applicationId())).filteredOn(c -> c.date().equals(OCT_6))
                .extracting(CreditRow::type, CreditRow::status, CreditRow::attendanceId, CreditRow::payrollMonth)
                .as("a rejected overtime pays nothing; the day keeps its own credit")
                .containsExactly(tuple("DAY", "RELEASED", tuesday.row().id(), OCT_1));
        assertThat(publications(a)).as("every decision published its day again").isEqualTo(4);
        assertThat(failedPublications(a)).isZero();
    }

    // ============================================================================== (c) a pending day-held decision

    /**
     * (c) A pending decision about the day itself - here its manual entry - holds the whole day: the entry publishes no
     * event, so nothing is credited, and "retry now" (the sweep, plan §18 AP-8) doesn't credit it either: it reports
     * the day waiting for its approval. Once another admin approves the entry, the approval's event credits the day.
     */
    @Test
    void aPendingManualEntryHoldsTheDay_untilTheApprovalsEventCreditsIt() {
        Assignment a = dailyAssignment(OCT_5, false);
        AttendanceDetailView day = enter(a, OCT_5, NINE_AM, SIX_PM);

        assertThat(publications(a)).as("a day still waiting publishes nothing").isZero();
        SweepOutcome retry = sweep.sweepOne(a.applicationId());
        assertThat(retry.waiting()).isNotNull();
        assertThat(retry.waiting().date()).isEqualTo(OCT_5);
        assertThat(retry.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.APPROVAL_PENDING);
        assertThat(fx.credits(a.applicationId())).as("nothing credits a day still held").isEmpty();

        approve(decision(day, ApprovalSubject.MANUAL_ENTRY), null);
        awaitTheListener(a);

        assertThat(fx.credits(a.applicationId()))
                .extracting(CreditRow::date, CreditRow::type, CreditRow::status, CreditRow::attendanceId,
                        CreditRow::payrollMonth)
                .containsExactly(tuple(OCT_5, "DAY", "RELEASED", day.row().id(), OCT_1));
        assertThat(publications(a)).as("one event: the approval's").isEqualTo(1);
        assertThat(failedPublications(a)).isZero();
    }

    // ================================================================================ (d) the same day, many events

    /**
     * (d) The same day finalized three times - its approval, then the same event twice more at once, as a redelivery
     * would send it - still has one credit set. The listeners queue up on the day's row lock, and payroll makes only
     * the credits the day doesn't have yet: here a worked Sunday's DAY and Week-off Work, once each. None of them
     * fails.
     */
    @Test
    void theSameDayFinalizedThreeTimesHasOneCreditSet() {
        Assignment a = dailyAssignment(OCT_1, false);
        // Sunday 4 Oct, the week-off, worked: week-off work needs no approval (Auto), so the entry opens no week-off
        // decision and the day pays its DAY and its Week-off Work.
        AttendanceDetailView sunday = enter(a, OCT_4, NINE_AM, SIX_PM);
        assertThat(sunday.row().approvals()).extracting(AttendanceApprovalView::subject)
                .containsExactly(ApprovalSubject.MANUAL_ENTRY);

        approve(decision(sunday, ApprovalSubject.MANUAL_ENTRY), null);
        publishTheDayAgain(a, sunday.row().id(), OCT_4, 2);
        awaitTheListener(a);

        assertThat(fx.credits(a.applicationId()))
                .extracting(CreditRow::date, CreditRow::type, CreditRow::status, CreditRow::attendanceId,
                        CreditRow::payrollMonth)
                .containsExactly(tuple(OCT_4, "DAY", "RELEASED", sunday.row().id(), OCT_1),
                        tuple(OCT_4, "WEEK_OFF_WORK", "RELEASED", sunday.row().id(), OCT_1));
        assertThat(publications(a)).as("three events, three publications").isEqualTo(3);
        assertThat(failedPublications(a)).as("the repeats found the credits made and added none").isZero();
    }

    // ===================================================================================== (e) a failing listener

    /**
     * (e) A credit the listener can't make leaves its publication FAILED and nothing saved for the day: the day's
     * transaction rolls back whole. The cause is the test's own data: the vacancy's pay terms are moved to start on
     * 20 Oct, so payroll has no terms to pay 6 Oct by (no global setting is touched). Once the terms start on 1 Oct
     * again, "retry now" (the sweep, plan §18 AP-8) credits the day. The failed publication stays as it is: it waits
     * for a restart's republish or step 1h-4's resubmission, which would add nothing (payroll never credits a day
     * twice).
     */
    @Test
    void aCreditThatFailsLeavesItsPublicationFailedAndNothingSaved_andRetryNowCreditsItOnceTheCauseIsFixed() {
        Assignment a = dailyAssignment(OCT_1, false);
        moveThePayTermsStart(a, OCT_20);
        AttendanceDetailView day = enter(a, OCT_6, NINE_AM, SIX_PM);

        approve(decision(day, ApprovalSubject.MANUAL_ENTRY), null);
        awaitTheListener(a);

        assertThat(publications(a)).isEqualTo(1);
        assertThat(failedPublications(a)).as("the listener rethrew payroll's refusal").isEqualTo(1);
        assertThat(fx.credits(a.applicationId())).as("nothing saved for the day").isEmpty();

        moveThePayTermsStart(a, a.start());
        SweepOutcome retry = sweep.sweepOne(a.applicationId());

        // The listener is done with this assignment (its one publication failed, and nothing retries it now), so the
        // credit is the sweep's own.
        assertThat(retry.creditsCreated()).isEqualTo(1);
        assertThat(retry.waiting()).as("1 Oct has no attendance: reported, and the walk went on past it").isNotNull();
        assertThat(retry.waiting().date()).isEqualTo(OCT_1);
        assertThat(retry.waiting().reason()).isEqualTo(PayrollSweepResult.WaitingReason.ATTENDANCE_MISSING);
        assertThat(fx.credits(a.applicationId()))
                .extracting(CreditRow::date, CreditRow::type, CreditRow::status, CreditRow::attendanceId,
                        CreditRow::payrollMonth)
                .containsExactly(tuple(OCT_6, "DAY", "RELEASED", day.row().id(), OCT_1));
        assertThat(failedPublications(a)).as("the sweep leaves the outbox alone").isEqualTo(1);
    }

    // ============================================================================================= helpers

    /** A new worker on a new one-worker Daily vacancy, employed from {@code start} to 31 Oct, no trial. */
    private Assignment dailyAssignment(LocalDate start, boolean overtimeAllowed) {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, DAILY_RATE, start, OCT_31, overtimeAllowed,
                null, null, false);
    }

    /**
     * A manual entry for {@code date} (IST times) by the fixture's admin, the maker, through the real service. Its
     * MANUAL_ENTRY decision waits for the approver, so the day isn't final yet (checked here).
     */
    private AttendanceDetailView enter(Assignment a, LocalDate date, LocalTime checkIn, LocalTime checkOut) {
        AttendanceDetailView day = manualAttendance.recordManualAttendance(a.applicationId(), date,
                instant(date, checkIn), instant(date, checkOut), fx.adminId());
        assertThat(decision(day, ApprovalSubject.MANUAL_ENTRY).status()).as("the entry waits for the approver")
                .isEqualTo(ApprovalStatus.PENDING);
        return day;
    }

    /** The entered day's current decision of {@code subject}. */
    private static AttendanceApprovalView decision(AttendanceDetailView day, ApprovalSubject subject) {
        return day.row().approvals().stream().filter(d -> d.subject() == subject).findFirst()
                .orElseThrow(() -> new AssertionError("The day has no current " + subject + " decision"));
    }

    /** Approves a decision as the approver; {@code approvedMinutes} only for overtime ({@code null}: as recorded). */
    private void approve(AttendanceApprovalView decision, Integer approvedMinutes) {
        approvals.approve(decision.id(), approverId, approvedMinutes, null, null);
    }

    /** Rejects a decision as the approver. */
    private void reject(AttendanceApprovalView decision) {
        approvals.reject(decision.id(), approverId, REJECT_REASON);
    }

    /** Waits until the listener has attempted (COMPLETED or FAILED) every credit publication about the assignment. */
    private void awaitTheListener(Assignment a) {
        CreditPublications.awaitAttempted(jdbc, a.applicationId());
    }

    /** How many credit publications about the assignment exist, in any status. */
    private int publications(Assignment a) {
        return CreditPublications.published(jdbc, List.of(a.applicationId()));
    }

    /** How many credit publications about the assignment failed. */
    private int failedPublications(Assignment a) {
        return CreditPublications.failed(jdbc, List.of(a.applicationId()));
    }

    /**
     * Publishes the day-final event for a day {@code copies} more times, in one transaction of its own, as a
     * redelivery would (a restart republishes a publication whose day was credited just before the process stopped).
     * Each event has a new id, so each is a publication of its own, handed to the listener after the commit - possibly
     * while the others still run.
     */
    private void publishTheDayAgain(Assignment a, UUID attendanceId, LocalDate date, int copies) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            for (int i = 0; i < copies; i++) {
                events.publishEvent(new AttendanceDayFinalizedEvent(UUID.randomUUID(), attendanceId,
                        a.applicationId(), date));
            }
        });
    }

    /**
     * Moves the start of the vacancy's locked pay terms ({@code vacancy_pay_structure.effective_from}, the test's own
     * row, moved the way the fixture moves it). Before that day payroll has no terms to pay a day by, and refuses it.
     */
    private void moveThePayTermsStart(Assignment a, LocalDate effectiveFrom) {
        jdbc.update("UPDATE vacancy_pay_structure SET effective_from = ? WHERE vacancy_id = ?", effectiveFrom,
                a.vacancyId());
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
