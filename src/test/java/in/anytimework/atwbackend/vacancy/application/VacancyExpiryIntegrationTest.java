package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyExpiryService.ExpiryRun;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistoryRepository;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The nightly expiry against the real database (2 Jan 2027 hardening, plan §18 BC-5) and the one-booking-per-worker
 * rule under a race (BC-7). The expiry ends a booking only once the payroll walk has settled it; the tests mark it
 * settled the way the walk does ({@code payroll_settled_at}).
 *
 * <p><b>Time.</b> Each test builds {@link VacancyExpiryServiceImpl} from the real beans with a fixed clock and runs it
 * on its own vacancies only ({@code expireAll}), so vacancies left by other tests are never touched. The fixture's
 * vacancies run 09:00-18:00 IST with Sunday off. Not {@code @Transactional}: every expiry commits, so
 * {@link CreditTestFixture#cleanUp()} waits for the background exit releases and deletes the rows.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VacancyExpiryIntegrationTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
    private static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);
    private static final BigDecimal DAY_RATE = new BigDecimal("1000.00");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private VacancyRepository vacancies;
    @Autowired
    private VacancyApplicationRepository applications;
    @Autowired
    private VacancyStatusHistoryRepository statusHistory;
    @Autowired
    private VacancyRefillSignalService refillSignals;
    @Autowired
    private PayrollSettingLookup settings;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private VacancyApplicationService applicationService;

    private CreditTestFixture fx;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
    }

    @AfterEach
    void cleanUp() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        fx.deleteMasterData();
    }

    /**
     * A vacancy that ended on Sat 31 Oct expires once its last check-out has closed: it becomes EXPIRED, its booking
     * ends with VACANCY_ENDED (the event the exit release and the open-day flag listen to), the history says the system
     * did it, and a second run changes nothing.
     */
    @Test
    void aPublishedVacancyPastItsEndDate_expires_andEndsItsBookings_once() {
        Assignment a = assign(OCT_1, OCT_31);
        settled(a);
        Instant now = at(LocalDate.of(2026, 11, 1), LocalTime.of(8, 0));
        assertThat(vacancies.findIdsToExpire(LocalDate.of(2026, 11, 1))).contains(a.vacancyId());

        assertThat(serviceAt(now).expireAll(List.of(a.vacancyId()), now)).isEqualTo(new ExpiryRun(1, 1, 0));

        assertThat(status(a.vacancyId())).isEqualTo("EXPIRED");
        Map<String, Object> booking = jdbc.queryForMap("SELECT assignment_ended_reason, assignment_ended_at, "
                + "assignment_ended_by_admin_id FROM vacancy_application WHERE id = ?", a.applicationId());
        assertThat(booking.get("assignment_ended_reason")).isEqualTo("VACANCY_ENDED");
        assertThat(((Timestamp) booking.get("assignment_ended_at")).toInstant()).isEqualTo(now);
        assertThat(booking.get("assignment_ended_by_admin_id")).isNull();
        assertThat(jdbc.queryForObject("SELECT headcount_filled FROM vacancy WHERE id = ?", Integer.class,
                a.vacancyId())).isZero();
        List<Map<String, Object>> history = jdbc.queryForList("SELECT from_status, to_status, changed_by_admin_id, "
                + "reason FROM vacancy_status_history WHERE vacancy_id = ? AND to_status = 'EXPIRED'", a.vacancyId());
        assertThat(history).hasSize(1);
        assertThat(history.getFirst().get("from_status")).isEqualTo("PUBLISHED");
        assertThat(history.getFirst().get("changed_by_admin_id")).isNull();
        assertThat((String) history.getFirst().get("reason")).contains("2026-10-31");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE serialized_event LIKE ? AND "
                + "serialized_event LIKE '%VACANCY_ENDED%'", Integer.class, "%" + a.applicationId() + "%"))
                .as("the booking-ended event, for the exit release and the open-day flag").isPositive();
        assertThat(vacancies.findIdsToExpire(LocalDate.of(2026, 11, 1))).doesNotContain(a.vacancyId());

        Instant later = now.plusSeconds(3600);
        assertThat(serviceAt(later).expireAll(List.of(a.vacancyId()), later)).isEqualTo(new ExpiryRun(0, 0, 0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vacancy_status_history WHERE vacancy_id = ? AND "
                + "to_status = 'EXPIRED'", Integer.class, a.vacancyId())).isEqualTo(1);
    }

    /**
     * A 22:00-06:00 shift on the last day (31 Oct) ends at 06:00 on 1 Nov: at 01:00 on 1 Nov the worker may still be
     * at work, so the vacancy waits; at 01:00 on 2 Nov it expires.
     */
    @Test
    void aNightShiftWaitsForItsLastCheckOut_andExpiresTheNextNight() {
        Assignment a = assign(OCT_1, OCT_31);
        settled(a);
        jdbc.update("UPDATE vacancy SET shift_start_time = ?, shift_end_time = ? WHERE id = ?",
                stored(LocalTime.of(22, 0)), stored(LocalTime.of(6, 0)), a.vacancyId());

        Instant firstNight = at(LocalDate.of(2026, 11, 1), LocalTime.of(1, 0));
        assertThat(serviceAt(firstNight).expireAll(List.of(a.vacancyId()), firstNight))
                .isEqualTo(new ExpiryRun(0, 0, 1));
        assertThat(status(a.vacancyId())).isEqualTo("PUBLISHED");
        assertThat(endedReason(a.applicationId())).isNull();

        Instant secondNight = at(LocalDate.of(2026, 11, 2), LocalTime.of(1, 0));
        assertThat(serviceAt(secondNight).expireAll(List.of(a.vacancyId()), secondNight))
                .isEqualTo(new ExpiryRun(1, 1, 0));
        assertThat(status(a.vacancyId())).isEqualTo("EXPIRED");
    }

    /**
     * A booking the payroll walk hasn't settled yet (its close-out may still have to record a last absence or a day-1
     * no-show, and an ended booking is never closed out again) keeps the vacancy waiting; once settled, it expires.
     */
    @Test
    void aBookingPayrollHasntSettled_keepsTheVacancyWaiting_untilItIsSettled() {
        Assignment a = assign(OCT_1, OCT_31);
        Instant now = at(LocalDate.of(2026, 11, 1), LocalTime.of(8, 0));

        assertThat(serviceAt(now).expireAll(List.of(a.vacancyId()), now)).isEqualTo(new ExpiryRun(0, 0, 1));
        assertThat(status(a.vacancyId())).isEqualTo("PUBLISHED");
        assertThat(endedReason(a.applicationId())).isNull();

        settled(a);
        assertThat(serviceAt(now).expireAll(List.of(a.vacancyId()), now)).isEqualTo(new ExpiryRun(1, 1, 0));
        assertThat(endedReason(a.applicationId())).isEqualTo("VACANCY_ENDED");
    }

    /** A cancel kept the started day (BB-13); once it is over, the booking ends with VACANCY_CANCELLED. */
    @Test
    void aCancelledVacancyWhoseKeptDayIsOver_endsItsBookings_andStaysCancelled() {
        Assignment a = assign(OCT_1, OCT_31);
        settled(a);
        jdbc.update("UPDATE vacancy SET status = 'CANCELLED' WHERE id = ?", a.vacancyId());
        Instant now = at(LocalDate.of(2026, 11, 1), LocalTime.of(8, 0));
        assertThat(vacancies.findIdsToExpire(LocalDate.of(2026, 11, 1))).contains(a.vacancyId());

        assertThat(serviceAt(now).expireAll(List.of(a.vacancyId()), now)).isEqualTo(new ExpiryRun(0, 1, 0));

        assertThat(status(a.vacancyId())).isEqualTo("CANCELLED");
        assertThat(endedReason(a.applicationId())).isEqualTo("VACANCY_CANCELLED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vacancy_status_history WHERE vacancy_id = ? AND "
                + "to_status = 'EXPIRED'", Integer.class, a.vacancyId())).isZero();
        assertThat(vacancies.findIdsToExpire(LocalDate.of(2026, 11, 1))).as("no active booking left")
                .doesNotContain(a.vacancyId());
    }

    /** The nightly list leaves out a vacancy still running, and the check on the status column holds. */
    @Test
    void theNightlyList_leavesOutARunningVacancy_andTheStatusCheckRefusesAnUnknownStatus() {
        LocalDate today = LocalDate.now(IST);
        Assignment running = assign(today.minusDays(3), today.plusDays(10));
        assertThat(vacancies.findIdsToExpire(today)).doesNotContain(running.vacancyId());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                        "UPDATE vacancy SET status = 'COMPLETED' WHERE id = ?", running.vacancyId()))
                .hasMessageContaining("chk_vacancy_status");
    }

    /**
     * Two admins book one worker onto two vacancies that share days, at the same moment (BC-7): the worker's booking
     * lock lets one in, and the other sees that booking and is refused.
     */
    @Test
    void twoBookingsOfOneWorkerOntoOverlappingVacanciesAtOnce_onlyOneIsMade() throws Exception {
        LocalDate today = LocalDate.now(IST);
        UUID vacancyA = openSlotVacancy(today.plusDays(10), today.plusDays(40));
        UUID vacancyB = openSlotVacancy(today.plusDays(20), today.plusDays(50));
        UUID worker = fx.newWorker();
        CyclicBarrier together = new CyclicBarrier(2);

        List<CompletableFuture<String>> attempts = new ArrayList<>();
        for (UUID vacancyId : List.of(vacancyA, vacancyB)) {
            attempts.add(CompletableFuture.supplyAsync(() -> {
                try {
                    together.await(10, TimeUnit.SECONDS);
                    applicationService.directAssign(vacancyId, worker, fx.adminId());
                    return "booked";
                } catch (BusinessRuleException e) {
                    return e.getMessage();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        List<String> outcomes = new ArrayList<>();
        for (CompletableFuture<String> attempt : attempts) {
            outcomes.add(attempt.get(60, TimeUnit.SECONDS));
        }

        assertThat(outcomes).filteredOn("booked"::equals).hasSize(1);
        assertThat(outcomes).filteredOn(o -> !"booked".equals(o)).singleElement().asString()
                .contains("This worker is already booked on vacancy");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vacancy_application WHERE worker_id = ? AND "
                + "status = 'ACCEPTED' AND assignment_ended_at IS NULL", Integer.class, worker)).isEqualTo(1);
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    private VacancyExpiryServiceImpl serviceAt(Instant now) {
        return new VacancyExpiryServiceImpl(vacancies, applications, statusHistory, refillSignals, settings, context,
                transactionManager, Clock.fixed(now, IST));
    }

    /** A Daily vacancy running {@code start} to {@code end} with one worker booked on it. */
    private Assignment assign(LocalDate start, LocalDate end) {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, DAY_RATE, start, end, false, null, null,
                false);
    }

    /** A published vacancy with one worker booked and one slot still open. */
    private UUID openSlotVacancy(LocalDate start, LocalDate end) {
        Assignment a = assign(start, end);
        jdbc.update("UPDATE vacancy SET headcount_required = 2 WHERE id = ?", a.vacancyId());
        return a.vacancyId();
    }

    /** What the payroll walk does once every day of the booking is credited. */
    private void settled(Assignment a) {
        jdbc.update("UPDATE vacancy_application SET payroll_settled_at = now() WHERE id = ?", a.applicationId());
    }

    private String status(UUID vacancyId) {
        return jdbc.queryForObject("SELECT status FROM vacancy WHERE id = ?", String.class, vacancyId);
    }

    private String endedReason(UUID applicationId) {
        return jdbc.queryForObject("SELECT assignment_ended_reason FROM vacancy_application WHERE id = ?",
                String.class, applicationId);
    }

    private static Instant at(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(IST).toInstant();
    }

    /**
     * A shift time as Hibernate stores it: {@code hibernate.jdbc.time_zone=UTC} moves a {@code LocalTime} from the JVM's
     * zone to UTC, so raw SQL must write the moved value.
     */
    private static LocalTime stored(LocalTime time) {
        return LocalDateTime.of(LocalDate.EPOCH, time).atZone(ZoneId.systemDefault())
                .withZoneSameInstant(ZoneOffset.UTC).toLocalTime();
    }
}
