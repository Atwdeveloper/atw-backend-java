package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationAction;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationCompensationService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.cancellation.application.CancellationChargeQueryService;
import in.anytimework.atwbackend.payroll.cancellation.application.CancellationChargeView;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeStatus;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.vacancy.application.ConfirmCancellationCommand;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.application.VacancyWorkingDays;
import in.anytimework.atwbackend.vacancy.application.VacancyCancellationQuoteView;
import in.anytimework.atwbackend.vacancy.application.VacancyCancellationResultView;
import in.anytimework.atwbackend.vacancy.application.VacancyCancellationService;
import in.anytimework.atwbackend.vacancy.application.VacancyRefillSignalService;
import in.anytimework.atwbackend.vacancy.application.lookup.LeaveOnDayLookup;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistoryRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Payroll redesign step 2h (plan §4.7, §18 BB): an admin cancels or shortens a published vacancy for the company, sees
 * the Cancellation Compensation first and confirms it; payroll keeps the charge, a Super Admin can void it, a removed
 * day's Earned Leave goes back and an unpaid trial the company stopped is paid.
 *
 * <p><b>Time.</b> What is charged depends on "now" (the hours left before the first removed day's shift), so each test
 * builds {@link VacancyCancellationService} itself with a fixed clock, from the real beans, and runs it in a
 * transaction like the proxied bean would. The vacancies run 09:00-18:00 IST with Sunday off; "Earliest check-in" is 2
 * hours and the Cancellation windows are the V70 starting values: more than 24 h 0%, within 24 h 25%, within 12 h 50%,
 * within 3 h 100%.</p>
 *
 * <p>Not {@code @Transactional}: the confirm commits, so {@link #cleanUp()} deletes the charges and their background
 * events, then {@link CreditTestFixture#cleanUp()} the rest.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VacancyCancellationIntegrationTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final BigDecimal DAY_RATE = new BigDecimal("1000.00");
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    /** Tuesday 10 Nov 2026, 20:00 IST: today's check-in has opened; tomorrow's 09:00 shift is 13 hours away (25%). */
    private static final LocalDate NOV_10 = LocalDate.of(2026, 11, 10);
    private static final LocalTime EIGHT_PM = LocalTime.of(20, 0);
    private static final String GIVE_BACK_LISTENER = "attendance.give-back-el-for-removed-days";
    private static final String REDRAW_LISTENER = "attendance.redraw-el-for-restored-days";
    private static final String SALARY_MONTH_LISTENER = "attendance.salary-month-changed";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private VacancyRepository vacancies;
    @Autowired
    private VacancyApplicationRepository vacancyApplications;
    @Autowired
    private VacancyStatusHistoryRepository statusHistory;
    @Autowired
    private VacancyRefillSignalService refillSignals;
    @Autowired
    private CancellationCompensationService compensation;
    @Autowired
    private PayrollSettingLookup settings;
    @Autowired
    private VacancyPayTermsService payTerms;
    @Autowired
    private LeaveOnDayLookup leaveOnDay;
    @Autowired
    private WorkerLookupService workerLookup;
    @Autowired
    private VacancyWorkingDays workingDays;
    @Autowired
    private VacancyApplicationService applicationService;
    @Autowired
    private CancellationChargeQueryService charges;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private CreditTestFixture fx;
    private TransactionTemplate tx;
    private final List<UUID> vacancyIds = new ArrayList<>();

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        tx = new TransactionTemplate(transactionManager);
    }

    @AfterEach
    void cleanUp() {
        try {
            for (UUID vacancyId : vacancyIds) {
                for (String listener : List.of(GIVE_BACK_LISTENER, REDRAW_LISTENER)) {
                    await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(() ->
                            jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE listener_id = ? AND "
                                    + "status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED') AND serialized_event LIKE ?",
                                    Integer.class, listener, "%" + vacancyId + "%") == 0);
                    jdbc.update("DELETE FROM event_publication WHERE listener_id = ? AND serialized_event LIKE ?",
                            listener, "%" + vacancyId + "%");
                }
                for (UUID applicationId : jdbc.queryForList("SELECT id FROM vacancy_application WHERE vacancy_id = ?",
                        UUID.class, vacancyId)) {
                    await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(() ->
                            jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE listener_id = ? AND "
                                    + "status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED') AND serialized_event LIKE ?",
                                    Integer.class, SALARY_MONTH_LISTENER, "%" + applicationId + "%") == 0);
                    jdbc.update("DELETE FROM event_publication WHERE listener_id = ? AND serialized_event LIKE ?",
                            SALARY_MONTH_LISTENER, "%" + applicationId + "%");
                }
                jdbc.update("DELETE FROM cancellation_compensation_share WHERE cancellation_compensation_id IN "
                        + "(SELECT id FROM cancellation_compensation WHERE vacancy_id = ?)", vacancyId);
                jdbc.update("DELETE FROM cancellation_compensation WHERE vacancy_id = ?", vacancyId);
            }
        } finally {
            vacancyIds.clear();
            fx.cleanUp();
        }
    }

    @AfterAll
    void deleteMasterData() {
        fx.deleteMasterData();
    }

    // ============================================================================================ shorten

    /**
     * A shorten at 20:00 to today: tomorrow (09:00, 13 h away) is the first removed day, so each of the 2 booked
     * workers gets 25% of the ₹1,000 day rate. The same request id again answers the first confirm and saves nothing.
     */
    @Test
    void aShortenInsideTheWindow_chargesTheFirstRemovedDayForEachBookedWorker_once() {
        Assignment a = assign(VacancyType.DAILY, DAY_RATE, NOV_2, NOV_30);
        UUID second = addWorker(a);
        VacancyCancellationService service = serviceAt(NOV_10, EIGHT_PM);

        VacancyCancellationQuoteView quote = service.preview(a.vacancyId(), CancellationAction.SHORTEN, NOV_10);

        assertThat(quote.lastKeptDay()).isEqualTo(NOV_10);
        assertThat(quote.firstRemovedDay()).isEqualTo(NOV_10.plusDays(1));
        assertThat(quote.hoursBefore()).isEqualByComparingTo("13.00");
        assertThat(quote.windowPercent()).isEqualByComparingTo("25");
        assertThat(quote.oneDayWage()).isEqualByComparingTo("1000");
        assertThat(quote.workersBooked()).isEqualTo(2);
        assertThat(quote.shares()).extracting(VacancyCancellationQuoteView.Share::amount)
                .allSatisfy(amount -> assertThat(amount).isEqualByComparingTo("250.00"));
        assertThat(quote.total()).isEqualByComparingTo("500.00");
        assertThatThrownBy(() -> service.preview(a.vacancyId(), CancellationAction.SHORTEN, NOV_10.minusDays(1)))
                .as("today's check-in has opened, so today can't be removed")
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("earliest end date is " + NOV_10);

        UUID requestId = UUID.randomUUID();
        VacancyCancellationResultView done = confirm(service, a.vacancyId(), CancellationAction.SHORTEN, NOV_10,
                quote.fingerprint(), requestId);
        VacancyCancellationResultView again = confirm(service, a.vacancyId(), CancellationAction.SHORTEN, NOV_10,
                quote.fingerprint(), requestId);

        assertThat(done.status()).isEqualTo("AWAITING_PAYMENT");
        assertThat(done.total()).isEqualByComparingTo("500.00");
        assertThat(done.workersCharged()).isEqualTo(2);
        assertThat(done.vacancyStatus()).isEqualTo("PUBLISHED");
        assertThat(done.vacancyEndDate()).isEqualTo(NOV_10);
        assertThat(done.alreadyConfirmed()).isFalse();
        assertThat(again.alreadyConfirmed()).isTrue();
        assertThat(again.compensationId()).isEqualTo(done.compensationId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cancellation_compensation WHERE vacancy_id = ?",
                Integer.class, a.vacancyId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT end_date FROM vacancy WHERE id = ?", LocalDate.class, a.vacancyId()))
                .isEqualTo(NOV_10);

        CancellationChargeView detail = charges.get(done.compensationId());
        assertThat(detail.action()).isEqualTo("SHORTEN");
        assertThat(detail.oldEndDate()).isEqualTo(NOV_30);
        assertThat(detail.requestedBy()).isEqualTo("Ravi, HR, phoned at 19:45");
        assertThat(detail.confirmedByAdminId()).isEqualTo(fx.adminId());
        assertThat(detail.shares()).extracting(CancellationChargeView.Share::workerId)
                .containsExactlyInAnyOrder(a.workerId(), second);
        assertThat(detail.workersCharged()).isEqualTo(2);
    }

    // ============================================================================================= cancel

    /**
     * A preview at 20:00 (13 h, 25%) confirmed after midnight (9 h, 50%) is refused and changes nothing; confirmed
     * from a fresh preview it keeps the started day (10 Nov, the new end date), marks the vacancy CANCELLED and
     * charges 50%. The worker's booking stays: the sweep ends it after the end date.
     */
    @Test
    void aCancelKeepsTheStartedDay_andAChargeThatChangedSinceThePreviewIsRefused() {
        Assignment a = assign(VacancyType.DAILY, DAY_RATE, NOV_2, NOV_30);
        VacancyCancellationQuoteView early = serviceAt(NOV_10, EIGHT_PM)
                .preview(a.vacancyId(), CancellationAction.CANCEL, null);
        VacancyCancellationService afterMidnight = serviceAt(NOV_10.plusDays(1), LocalTime.MIDNIGHT);

        assertThat(early.windowPercent()).isEqualByComparingTo("25");
        assertThatThrownBy(() -> confirm(afterMidnight, a.vacancyId(), CancellationAction.CANCEL, null,
                early.fingerprint(), UUID.randomUUID())).isInstanceOf(ConflictException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM vacancy WHERE id = ?", String.class, a.vacancyId()))
                .as("a refused confirm changes nothing").isEqualTo("PUBLISHED");

        VacancyCancellationQuoteView late = afterMidnight.preview(a.vacancyId(), CancellationAction.CANCEL, null);
        VacancyCancellationResultView done = confirm(afterMidnight, a.vacancyId(), CancellationAction.CANCEL, null,
                late.fingerprint(), UUID.randomUUID());

        assertThat(late.lastKeptDay()).as("10 Nov's check-in opened; 11 Nov's hasn't").isEqualTo(NOV_10);
        assertThat(late.newStatus()).isEqualTo("CANCELLED");
        assertThat(done.total()).isEqualByComparingTo("500.00");
        assertThat(done.vacancyStatus()).isEqualTo("CANCELLED");
        assertThat(done.vacancyEndDate()).isEqualTo(NOV_10);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vacancy_status_history WHERE vacancy_id = ? AND "
                + "to_status = 'CANCELLED'", Integer.class, a.vacancyId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT assignment_ended_at IS NULL FROM vacancy_application WHERE id = ?",
                Boolean.class, a.applicationId())).isTrue();
        assertThatThrownBy(() -> afterMidnight.preview(a.vacancyId(), CancellationAction.CANCEL, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already cancelled");
        assertThatThrownBy(() -> fx.extendVacancy(a.vacancyId(), NOV_30)).as("never edited or reopened (BB-9)")
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("(CANCELLED), so it can't be edited");
    }

    /**
     * A cancel two days before the first day keeps no day: every booking ends now (VACANCY_CANCELLED) and, with the
     * first day 37 hours away (more than 24 h, 0%), nothing is owed: a NO_CHARGE record.
     */
    @Test
    void aCancelBeforeTheFirstDay_endsEveryBooking_andOutsideTheWindowsChargesNothing() {
        Assignment a = assign(VacancyType.DAILY, DAY_RATE, NOV_10.plusDays(2), NOV_30);
        VacancyCancellationService service = serviceAt(NOV_10, EIGHT_PM);

        VacancyCancellationQuoteView quote = service.preview(a.vacancyId(), CancellationAction.CANCEL, null);
        VacancyCancellationResultView done = confirm(service, a.vacancyId(), CancellationAction.CANCEL, null,
                quote.fingerprint(), UUID.randomUUID());

        assertThat(quote.lastKeptDay()).isNull();
        assertThat(quote.windowPercent()).isEqualByComparingTo("0");
        assertThat(quote.shares()).isEmpty();
        assertThat(done.status()).isEqualTo("NO_CHARGE");
        assertThat(done.total()).isEqualByComparingTo("0");
        assertThat(done.vacancyStatus()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT assignment_ended_reason FROM vacancy_application WHERE id = ?",
                String.class, a.applicationId())).isEqualTo("VACANCY_CANCELLED");
        assertThat(jdbc.queryForObject("SELECT headcount_filled FROM vacancy WHERE id = ?", Integer.class,
                a.vacancyId())).isZero();
    }

    // ===================================================================================== who is charged

    /**
     * A worker on approved leave on the first removed day loses nothing, so only the other is charged for; a removed
     * Sunday (week-off) is skipped to the Monday.
     */
    @Test
    void aWorkerOnApprovedLeaveThatDayIsNotChargedFor_andAWeekOffIsSkipped() {
        Assignment a = assign(VacancyType.DAILY, DAY_RATE, NOV_2, NOV_30);
        UUID second = addWorker(a);
        LocalDate saturday = LocalDate.of(2026, 11, 14);
        LocalDate sunday = saturday.plusDays(1);
        LocalDate monday = sunday.plusDays(1);
        fx.elLeaveDay(assignmentOf(a, second), monday);

        VacancyCancellationQuoteView fromSunday = serviceAt(sunday, EIGHT_PM)
                .preview(a.vacancyId(), CancellationAction.SHORTEN, sunday);
        VacancyCancellationQuoteView fromSaturday = serviceAt(saturday, EIGHT_PM)
                .preview(a.vacancyId(), CancellationAction.SHORTEN, saturday);

        assertThat(fromSunday.firstRemovedDay()).isEqualTo(monday);
        assertThat(fromSunday.workersBooked()).isEqualTo(1);
        assertThat(fromSunday.workersOnLeave()).isEqualTo(1);
        assertThat(fromSunday.shares()).extracting(VacancyCancellationQuoteView.Share::workerId)
                .containsExactly(a.workerId());
        assertThat(fromSunday.total()).isEqualByComparingTo("250.00");
        assertThat(fromSaturday.firstRemovedDay()).as("Sunday is a week-off").isEqualTo(monday);
        assertThat(fromSaturday.hoursBefore()).isEqualByComparingTo("37.00");
        assertThat(fromSaturday.total()).isEqualByComparingTo("0");
    }

    /**
     * Plan §18 BC-8: a festival is a day off, like a week-off. Shortened to Sunday 15 Nov (a week-off) with Monday 16 Nov
     * a company festival, the first removed working day is Tuesday 17 Nov: at 20:00 on the Sunday that is 37 hours
     * away, outside every window, so nothing is charged (without the festival it would be Monday, 13 hours away: 25%).
     */
    @Test
    void aFestivalOnTheFirstRemovedDayIsSkipped_likeAWeekOff() {
        CreditTestFixture.Company company = fx.newCompany();
        Assignment a = fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAY_RATE, NOV_2, NOV_30, false, null,
                null, false);
        vacancyIds.add(a.vacancyId());
        LocalDate sunday = LocalDate.of(2026, 11, 15);
        UUID festival = UUID.randomUUID();
        jdbc.update("INSERT INTO payroll_festival (id, company_id, festival_date, name, multiplier, scope) "
                + "VALUES (?, ?, ?, 'Test festival', 2, 'ALL')", festival, company.id(), sunday.plusDays(1));
        try {
            VacancyCancellationQuoteView quote = serviceAt(sunday, EIGHT_PM)
                    .preview(a.vacancyId(), CancellationAction.SHORTEN, sunday);

            assertThat(quote.firstRemovedDay()).isEqualTo(sunday.plusDays(2));
            assertThat(quote.hoursBefore()).isEqualByComparingTo("37.00");
            assertThat(quote.total()).isEqualByComparingTo("0");
        } finally {
            jdbc.update("DELETE FROM payroll_festival WHERE id = ?", festival);
        }
    }

    /** A Salary vacancy's one-day wage is the salary ÷ the days in that month: ₹30,000 ÷ 30 in November. */
    @Test
    void aSalaryVacancysOneDayWage_isTheSalaryOverTheDaysInTheMonth() {
        Assignment a = assign(VacancyType.SALARY, new BigDecimal("30000.00"), NOV_2, NOV_30);

        VacancyCancellationQuoteView quote = serviceAt(NOV_10, EIGHT_PM)
                .preview(a.vacancyId(), CancellationAction.SHORTEN, NOV_10);

        assertThat(quote.oneDayWage()).isEqualByComparingTo("1000");
        assertThat(quote.total()).isEqualByComparingTo("250.00");
    }

    // ======================================================================================== after it

    /** The Earned Leave drawn for a removed leave day goes back to the balance; a kept day's stays drawn. */
    @Test
    void theEarnedLeaveDrawnForARemovedDay_goesBackToTheBalance() {
        Assignment a = assign(VacancyType.DAILY, DAY_RATE, NOV_2, NOV_30);
        LocalDate kept = NOV_10.minusDays(1);
        LocalDate removed = NOV_10.plusDays(2);
        fx.elLeaveDay(a, kept);
        fx.elLeaveDay(a, removed);
        jdbc.update("INSERT INTO worker_el_balance (id, worker_id, company_id, el_days_accrued, el_days_used) "
                + "VALUES (?, ?, ?, 5, 2)", UUID.randomUUID(), a.workerId(), a.companyId());
        VacancyCancellationService service = serviceAt(NOV_10, EIGHT_PM);

        VacancyCancellationQuoteView quote = service.preview(a.vacancyId(), CancellationAction.SHORTEN, NOV_10);
        confirm(service, a.vacancyId(), CancellationAction.SHORTEN, NOV_10, quote.fingerprint(), UUID.randomUUID());

        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(() ->
                !elApplied(a, removed));
        assertThat(elApplied(a, kept)).isTrue();
        assertThat(jdbc.queryForObject("SELECT el_days_used FROM worker_el_balance WHERE worker_id = ?",
                BigDecimal.class, a.workerId())).isEqualByComparingTo("1");
    }

    /**
     * A Salary leave day removed by a shorten gives its Earned Leave back; when an extension brings the day back it
     * draws the EL again (BB-9), so the round trip leaves the leave paid and the balance as it was.
     */
    @Test
    void aRemovedLeaveDayThatAnExtensionBringsBack_drawsItsEarnedLeaveAgain() {
        // Future dates: the extension goes through the real update, which runs on today's clock and extends only a
        // vacancy whose end date hasn't passed (plan §18 BC-1). A Monday to a Monday four weeks on.
        LocalDate start = LocalDate.now(IST).plusDays(7).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        LocalDate end = start.plusDays(28);
        LocalDate shortenedTo = start.plusDays(8);      // a Tuesday
        LocalDate removed = shortenedTo.plusDays(2);    // a Thursday
        Assignment a = assign(VacancyType.SALARY, new BigDecimal("30000.00"), start, end);
        fx.elLeaveDay(a, removed);
        jdbc.update("INSERT INTO worker_el_balance (id, worker_id, company_id, el_days_accrued, el_days_used) "
                + "VALUES (?, ?, ?, 5, 1)", UUID.randomUUID(), a.workerId(), a.companyId());
        VacancyCancellationService service = serviceAt(shortenedTo, EIGHT_PM);
        VacancyCancellationQuoteView quote = service.preview(a.vacancyId(), CancellationAction.SHORTEN, shortenedTo);
        confirm(service, a.vacancyId(), CancellationAction.SHORTEN, shortenedTo, quote.fingerprint(), UUID.randomUUID());
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(() ->
                !elApplied(a, removed));
        assertThat(elReturnedForRemovedDay(a, removed)).isTrue();
        assertThat(elDaysUsed(a)).isEqualByComparingTo("0");

        fx.extendVacancy(a.vacancyId(), end);

        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(() ->
                elApplied(a, removed));
        assertThat(elReturnedForRemovedDay(a, removed)).isFalse();
        assertThat(elDaysUsed(a)).isEqualByComparingTo("1");
    }

    /**
     * Inside an unpaid 4-hour trial the worker did 2 hours on 1 Oct, then the company cancelled: the held day is
     * paid when the sweep settles the assignment, not forfeited (BB-6: the company ended the work).
     */
    @Test
    void aCompanyCancelInsideAnUnpaidTrial_paysTheHeldTrialDay() {
        LocalDate oct1 = LocalDate.of(2026, 10, 1);
        Assignment a = assign(VacancyType.DAILY, DAY_RATE, oct1, LocalDate.of(2026, 10, 31), 4);
        fx.present(a, oct1, LocalTime.of(9, 0), LocalTime.of(11, 0), null);
        assertThat(sweep.sweepOne(a.applicationId()).creditsCreated()).as("1 Oct, held").isEqualTo(1);
        VacancyCancellationService service = serviceAt(oct1, EIGHT_PM);

        VacancyCancellationQuoteView quote = service.preview(a.vacancyId(), CancellationAction.CANCEL, null);
        confirm(service, a.vacancyId(), CancellationAction.CANCEL, null, quote.fingerprint(), UUID.randomUUID());

        assertThat(sweep.sweepOne(a.applicationId()).settled()).isTrue();
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::status).containsExactly("RELEASED");
        Instant confirmedAt = oct1.atTime(EIGHT_PM).atZone(IST).toInstant();
        assertThat(compensation.cutShortBetween(a.vacancyId(), confirmedAt.minusSeconds(3600), null)).isTrue();
        assertThat(compensation.cutShortBetween(a.vacancyId(), confirmedAt.plusSeconds(1), null))
                .as("booked only after the confirm").isFalse();
        assertThat(compensation.cutShortBetween(a.vacancyId(), null, confirmedAt.minusSeconds(1)))
                .as("ended before the confirm").isFalse();
    }

    // =============================================================================================== void

    /**
     * What each company owes lists the charge awaiting payment; a void (ATW's mistake) makes it VOIDED and drops it
     * from that list, and only a charge awaiting payment can be voided.
     */
    @Test
    void aChargeAwaitingPaymentIsListedUntilItIsVoided_andOnlyThoseCanBeVoided() {
        Assignment a = assign(VacancyType.DAILY, DAY_RATE, NOV_2, NOV_30);
        VacancyCancellationService service = serviceAt(NOV_10, EIGHT_PM);
        VacancyCancellationQuoteView quote = service.preview(a.vacancyId(), CancellationAction.SHORTEN, NOV_10);
        UUID id = confirm(service, a.vacancyId(), CancellationAction.SHORTEN, NOV_10, quote.fingerprint(),
                UUID.randomUUID()).compensationId();

        assertThat(charges.awaitingByCompany()).filteredOn(c -> c.companyId().equals(a.companyId()))
                .singleElement().satisfies(c -> {
                    assertThat(c.charges()).isEqualTo(1);
                    assertThat(c.total()).isEqualByComparingTo("250.00");
                });
        assertThat(charges.list(a.companyId(), a.vacancyId(), CancellationChargeStatus.AWAITING_PAYMENT,
                PageRequest.of(0, 20)).content()).extracting(CancellationChargeView::id).containsExactly(id);

        CancellationChargeView voided = charges.voidCharge(id, "  Wrong vacancy picked  ", fx.adminId());

        assertThat(voided.status()).isEqualTo("VOIDED");
        assertThat(voided.voidReason()).isEqualTo("Wrong vacancy picked");
        assertThat(voided.voidedByAdminId()).isEqualTo(fx.adminId());
        assertThat(charges.awaitingByCompany()).noneMatch(c -> c.companyId().equals(a.companyId()));
        assertThatThrownBy(() -> charges.voidCharge(id, "again", fx.adminId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("VOIDED");
    }

    // ============================================================================================ helpers

    private Assignment assign(VacancyType type, BigDecimal rate, LocalDate start, LocalDate end) {
        return assign(type, rate, start, end, null);
    }

    private Assignment assign(VacancyType type, BigDecimal rate, LocalDate start, LocalDate end,
                              Integer unpaidTrialHours) {
        Assignment a = fx.assign(fx.newWorker(), fx.company(), type, rate, start, end, false, null, unpaidTrialHours,
                false);
        vacancyIds.add(a.vacancyId());
        return a;
    }

    /**
     * Books a second worker on the vacancy (one more place first), joined on its first day. The real assign refuses a
     * vacancy with no working day left, so its end date is moved past today for the assign and back afterwards.
     */
    private UUID addWorker(Assignment a) {
        UUID worker = fx.newWorker();
        jdbc.update("UPDATE vacancy SET headcount_required = headcount_required + 1, end_date = ? WHERE id = ?",
                LocalDate.now(IST).plusDays(30), a.vacancyId());
        UUID applicationId = applicationService.directAssign(a.vacancyId(), worker, fx.adminId()).id();
        jdbc.update("UPDATE vacancy SET end_date = ? WHERE id = ?", a.end(), a.vacancyId());
        jdbc.update("UPDATE vacancy_application SET responded_at = ? WHERE id = ?",
                a.start().atStartOfDay(IST).toOffsetDateTime(), applicationId);
        return worker;
    }

    private Assignment assignmentOf(Assignment a, UUID workerId) {
        UUID applicationId = jdbc.queryForObject("SELECT id FROM vacancy_application WHERE vacancy_id = ? AND "
                + "worker_id = ?", UUID.class, a.vacancyId(), workerId);
        return new Assignment(applicationId, a.vacancyId(), workerId, a.companyId(), a.companyAddressId(),
                a.designationId(), a.type(), a.payRate(), a.start(), a.end());
    }

    private boolean elApplied(Assignment a, LocalDate date) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT el_applied FROM leave_application WHERE "
                + "vacancy_application_id = ? AND leave_date = ?", Boolean.class, a.applicationId(), date));
    }

    private boolean elReturnedForRemovedDay(Assignment a, LocalDate date) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT el_returned_for_removed_day FROM leave_application "
                + "WHERE vacancy_application_id = ? AND leave_date = ?", Boolean.class, a.applicationId(), date));
    }

    private BigDecimal elDaysUsed(Assignment a) {
        return jdbc.queryForObject("SELECT el_days_used FROM worker_el_balance WHERE worker_id = ?", BigDecimal.class,
                a.workerId());
    }

    /** The service with its clock at {@code time} IST on {@code date}, acting as the test admin. */
    private VacancyCancellationService serviceAt(LocalDate date, LocalTime time) {
        CurrentAdmin admin = mock(CurrentAdmin.class);
        when(admin.id()).thenReturn(Optional.of(fx.adminId()));
        when(admin.email()).thenReturn(Optional.of("cancel-test@example.com"));
        return new VacancyCancellationService(vacancies, vacancyApplications, statusHistory, refillSignals,
                compensation, settings, payTerms, leaveOnDay, workerLookup, workingDays, context, admin,
                Clock.fixed(date.atTime(time).atZone(IST).toInstant(), IST));
    }

    private VacancyCancellationResultView confirm(VacancyCancellationService service, UUID vacancyId,
                                                  CancellationAction action, LocalDate newEndDate,
                                                  String fingerprint, UUID requestId) {
        return inTransaction(() -> service.confirm(vacancyId, new ConfirmCancellationCommand(action, newEndDate,
                fingerprint, "Ravi, HR, phoned at 19:45", requestId)));
    }

    private <T> T inTransaction(Supplier<T> action) {
        return tx.execute(status -> action.get());
    }
}
