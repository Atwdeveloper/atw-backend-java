package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.company.domain.CompanyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;

/**
 * Dev-only one-off data seeder: populates Vacancy/Attendance/Payroll (plus every prerequisite -
 * industries, skill categories, designations, minimum wage rates, companies, workers) with realistic,
 * internally-consistent dummy data covering every lifecycle state and edge case these three modules
 * support, so the admin UI can be clicked through end-to-end without hand-creating each record.
 *
 * <p><strong>Only runs under the {@code seed} Spring profile</strong> - never active in {@code local}
 * (day-to-day dev), {@code test}, or production (which leaves {@code SPRING_PROFILES_ACTIVE} unset
 * entirely - see {@code HANDOVER.md}). To run it once: start the app with
 * {@code SPRING_PROFILES_ACTIVE=local,seed} (multiple comma-separated profiles both apply) against an empty, freshly
 * migrated database; go back to plain {@code local} for ordinary day-to-day use afterward - the seeder bean is not
 * even created under any other profile, so nothing re-runs or duplicates on a normal restart.</p>
 *
 * <p>Refuses to run a second time against a database that already has any company in it (a company is
 * the first thing phase 2 creates), rather than trying to be clever about partial re-seeding. To get a
 * completely fresh dataset, wipe/recreate the local database and let Flyway re-migrate from scratch
 * before running with {@code seed} again.</p>
 *
 * <p><strong>Dates.</strong> The history starts on fixed dates (the vacancies start between 15 Sep and 7 Dec 2026)
 * and runs up to yesterday, read from the application clock when the run starts ({@link SeedContext#today}), because
 * the payroll sweep and the missed-day close-out both look at every day up to yesterday: a history that stopped
 * earlier would be closed out as absences and auto-exit everyone. Two dev-only back-datings (direct SQL, explained
 * where they happen) let payroll credit those past days: each published vacancy's pay-terms lock starts on the
 * vacancy's start date ({@code DevSeedVacancies}), and each deduction counts as created on the worker's first day
 * ({@code DevSeedPayroll}).</p>
 *
 * <p><strong>The order of the steps in {@link #run} matters:</strong></p>
 * <ul>
 *   <li><b>1.</b> Attendance up to yesterday for everyone, but only day 1 of Ajay's (machine_operator_a). Since
 *   payroll redesign step 1h-3 each day an approval makes final is credited by the day-final event's listener, on
 *   another thread, once that approval has committed (plan §18 AP-4).</li>
 *   <li><b>2.</b> The first sweep, one assignment at a time ({@code sweepOne}). It credits whatever the listener hasn't
 *   credited yet; Ajay's day 1 and Sanjay's (machine_operator_b) only day are saved HELD: their 2-day unpaid trial isn't
 *   passed yet. It must not be {@code runSweep()}, which closes out missed days first and would turn Ajay's
 *   not-yet-seeded days into absences and auto-exit them.</li>
 *   <li><b>3.</b> The endings: Vijay (security_guard_c) removed, company-caused, and their slot refilled with a fresh
 *   hire; Sanjay let go after failing their trial.</li>
 *   <li><b>4.</b> The rest of Ajay's attendance: their trial is passed now.</li>
 *   <li><b>5 and 6.</b> The real sweep ({@code runSweep()}): it first closes out missed days (loader_a's three
 *   absences auto-exit them, warehouse_packer's day 1 is a no-show), then sweeps every assignment not yet settled -
 *   releases Ajay's HELD day, forfeits Sanjay's HELD credits, credits the remaining days and settles the finished
 *   assignments. No separate close-out call is needed.</li>
 *   <li><b>7.</b> The month release and full close for two companies: Shree Ram's September to November released
 *   and fully closed, BlueOak's November released only. Apex and Metro stay open, so their Salary pay stays
 *   Pending.</li>
 *   <li><b>8.</b> One auto-raised anomaly resolved.</li>
 *   <li><b>9.</b> The wallet ({@link DevSeedWallet}): verified bank accounts and withdrawals in every status, made
 *   from the Released pay of the steps before.</li>
 * </ul>
 * <p><strong>Waiting for the day credits</strong> (plan §18 AP-4). Before steps 3, 5 and 7 the run waits, polling every
 * 500 ms for up to 2 minutes, until the listener has no day-final event still waiting or being processed
 * ({@link #awaitDayCredits}), so each of those steps starts from the credits the steps before it made. It then logs how
 * many of those events failed and goes on: the sweep retries a day whose credit failed, so a failure never stops the
 * seed.</p>
 * <p>Each sweep pass logs a short summary (counts, problems, assignments waiting), and the run ends with a summary of
 * every seeded worker's credits by status and which assignments are settled.</p>
 *
 * <p><strong>Deliberately NOT {@code @Transactional}.</strong> Every phase commits as it goes. The close-out runs each
 * assignment in its own {@code REQUIRES_NEW} transaction, which cannot see rows an enclosing, not-yet-committed
 * transaction wrote (this was tried once: every lookup failed and the sweep silently credited nothing), and the sweep
 * commits each credited day on its own so one failing day keeps the days before it. Retry safety comes instead from
 * the refuse-if-seeded guard above and the reuse-if-present lookups in {@link DevSeedReferenceData} for the rows a
 * failed attempt can leave behind before that guard would trip.</p>
 */
@Component
@Profile("seed")
public class DevDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);

    /**
     * The day-final event listener's id in {@code event_publication.listener_id}: the attendance module's
     * {@code AttendanceDayFinalizedListener.ID}, restated here because that listener is package-private.
     */
    private static final String DAY_CREDIT_LISTENER_ID = "attendance.credit-final-day";
    /** How often, and for how long at most, the run polls for the day credits before a step. */
    private static final Duration DAY_CREDIT_POLL = Duration.ofMillis(500);
    private static final Duration DAY_CREDIT_WAIT = Duration.ofMinutes(2);
    /**
     * The listener's publications still to deliver or being delivered (Spring Modulith's {@code PUBLISHED},
     * {@code PROCESSING} and {@code RESUBMITTED}). Never {@code completion_date IS NULL}: a FAILED publication has no
     * completion date either, and would hold every wait for its full 2 minutes.
     */
    private static final String COUNT_UNFINISHED = "SELECT count(*) FROM event_publication WHERE listener_id = ? "
            + "AND status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')";
    private static final String COUNT_FAILED = "SELECT count(*) FROM event_publication WHERE listener_id = ? "
            + "AND status = 'FAILED'";

    private final CompanyRepository companies;
    private final DevSeedReferenceData referenceData;
    private final DevSeedCompanies companiesAndWorkers;
    private final DevSeedVacancies vacancies;
    private final DevSeedAttendance attendance;
    private final DevSeedPayroll payroll;
    private final DevSeedWallet wallet;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public DevDataSeeder(CompanyRepository companies, DevSeedReferenceData referenceData,
                         DevSeedCompanies companiesAndWorkers, DevSeedVacancies vacancies,
                         DevSeedAttendance attendance, DevSeedPayroll payroll, DevSeedWallet wallet,
                         JdbcTemplate jdbc, Clock clock) {
        this.companies = companies;
        this.referenceData = referenceData;
        this.companiesAndWorkers = companiesAndWorkers;
        this.vacancies = vacancies;
        this.attendance = attendance;
        this.payroll = payroll;
        this.wallet = wallet;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (companies.count() > 0) {
            log.warn("[dev-seed] Skipping: {} company row(s) already exist. This seeder refuses to run "
                    + "twice - wipe/recreate the local database and re-migrate first if you want a fresh dataset.",
                    companies.count());
            return;
        }

        SeedContext ctx = new SeedContext(LocalDate.now(clock));
        if (!ctx.yesterday().isBefore(DevSeedVacancies.SEEDED_VACANCIES_END)) {
            throw new IllegalStateException("[dev-seed] The seeded vacancies end on " + DevSeedVacancies.SEEDED_VACANCIES_END
                    + ", so attendance up to " + ctx.yesterday() + " would fall outside them and the demo stories "
                    + "(pending approvals, forgotten check-out, units pending) would silently disappear. Move "
                    + "DevSeedVacancies.SEEDED_VACANCIES_END forward first.");
        }
        log.info("[dev-seed] Starting dev data seed for Vacancy/Attendance/Payroll (attendance up to {})...", ctx.yesterday());
        referenceData.seed(ctx);
        companiesAndWorkers.seed(ctx);
        vacancies.seedVacanciesAndAssignments(ctx); // also back-dates each vacancy's pay-terms lock to its start date
        payroll.seedDeductions(ctx);                 // back-dated to each worker's first day

        // 1. Attendance up to yesterday, except the rest of Ajay's history.
        attendance.seedMostAttendance(ctx);
        attendance.seedMachineOperatorAFirstDay(ctx);

        // 2. First sweep, one assignment at a time (no close-out): Ajay's day 1 and Sanjay's only day are saved HELD.
        payroll.sweepEachAssignment(ctx);

        // 3. Endings: Vijay removed and their slot refilled; Sanjay let go after failing their trial.
        awaitDayCredits("the endings (step 3)");
        vacancies.endSecurityGuardCRemoval(ctx);
        vacancies.endMachineOperatorBTrialFail(ctx);

        // 4. The rest of Ajay's attendance - their trial is passed now.
        attendance.seedMachineOperatorARemainder(ctx);

        // 5 + 6. The real sweep: close-out first (loader_a's auto-exit, warehouse_packer's no-show), then every
        // unsettled assignment (Ajay released, Sanjay forfeited, finished assignments settled).
        awaitDayCredits("the full sweep (steps 5 and 6)");
        payroll.runFullSweep(ctx);

        // 7. Month release and full close.
        awaitDayCredits("the month release (step 7)");
        payroll.seedMonthClose(ctx);

        // 8. One anomaly resolved, the rest left open as a worklist.
        payroll.resolveOneAnomaly(ctx);

        // 9. The wallet: bank accounts and withdrawals in every status.
        wallet.seed(ctx);

        payroll.logOutcome(ctx);
        log.info("[dev-seed] Done. {} companies, {} workers, {} vacancies, {} assignments seeded.",
                ctx.companies.size(), ctx.workers.size(), ctx.vacancies.size(), ctx.assignments.size());
    }

    /**
     * Waits until every day-final event published so far is credited or has failed (payroll redesign step 1h-3, plan
     * §18 AP-4): polls every 500 ms, for up to 2 minutes, until the day-credit listener has no publication still waiting
     * or being processed, then logs how many of its publications failed and returns. It never throws for a failed or a
     * slow credit, so the seed always goes on (the sweep retries a day whose credit failed). An interrupt ends the wait
     * early and keeps the thread's interrupt flag.
     *
     * @param nextStep the step about to run, for the log
     */
    private void awaitDayCredits(String nextStep) {
        long deadline = System.nanoTime() + DAY_CREDIT_WAIT.toNanos();
        long unfinished = countDayCreditPublications(COUNT_UNFINISHED);
        while (unfinished > 0 && System.nanoTime() - deadline < 0) {
            try {
                Thread.sleep(DAY_CREDIT_POLL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("[dev-seed] Interrupted while {} day credit(s) were still running; going on to {}.",
                        unfinished, nextStep);
                return;
            }
            unfinished = countDayCreditPublications(COUNT_UNFINISHED);
        }
        if (unfinished > 0) {
            log.warn("[dev-seed] {} day credit(s) still running after {} s; going on to {} anyway.", unfinished,
                    DAY_CREDIT_WAIT.toSeconds(), nextStep);
        }
        long failed = countDayCreditPublications(COUNT_FAILED);
        if (failed > 0) {
            log.warn("[dev-seed] {} day credit(s) failed so far (event_publication, listener {}); the sweep retries those "
                    + "days. Going on to {}.", failed, DAY_CREDIT_LISTENER_ID, nextStep);
        } else if (unfinished == 0) {
            log.info("[dev-seed] Day credits done, none failed; going on to {}.", nextStep);
        }
    }

    private long countDayCreditPublications(String sql) {
        Long count = jdbc.queryForObject(sql, Long.class, DAY_CREDIT_LISTENER_ID);
        return count != null ? count : 0;
    }
}
