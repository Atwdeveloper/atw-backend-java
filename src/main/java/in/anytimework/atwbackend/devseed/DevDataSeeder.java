package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.company.domain.CompanyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Dev-only one-off data seeder: populates Vacancy/Attendance/Payroll (plus every prerequisite -
 * industries, skill categories, designations, minimum wage rates, companies, workers) with realistic,
 * internally-consistent dummy data covering every lifecycle state and edge case these three modules
 * support, so the admin UI can be clicked through end-to-end without hand-creating each record.
 *
 * <p><strong>Only runs under the {@code seed} Spring profile</strong> - never active in {@code local}
 * (day-to-day dev), {@code test}, or production (which leaves {@code SPRING_PROFILES_ACTIVE} unset
 * entirely - see {@code HANDOVER.md}). To run it once: start the app with
 * {@code SPRING_PROFILES_ACTIVE=local,seed} (multiple comma-separated profiles both apply); go back to
 * plain {@code local} for ordinary day-to-day use afterward - the seeder bean is not even created under
 * any other profile, so nothing re-runs or duplicates on a normal restart.</p>
 *
 * <p>Refuses to run a second time against a database that already has any company in it (a company is
 * the first thing phase 2 creates), rather than trying to be clever about partial re-seeding. To get a
 * completely fresh dataset, wipe/recreate the local database and let Flyway re-migrate from scratch
 * before running with {@code seed} again.</p>
 *
 * <p><strong>Deliberately NOT {@code @Transactional}.</strong> It's tempting to wrap {@link #run} in one
 * transaction so a failure partway through rolls back everything this attempt wrote, instead of leaving
 * a half-seeded database that then blocks the next attempt at a different point than the last one - this
 * was tried, after a devseed admin row created early on survived a later-phase failure and collided with
 * itself on the very next retry. It made things worse: {@code PayrollCreditSweepService.runSweep()}
 * deliberately runs each assignment's crediting in its own {@code REQUIRES_NEW} transaction (so one
 * assignment's failure can't roll back another's credit in the same pass) - correct, desirable behavior
 * in production, where the sweep always runs decoupled from whatever request last wrote attendance.
 * {@code REQUIRES_NEW} suspends the ambient transaction and opens a genuinely separate one, which under
 * Postgres MVCC cannot see anything the suspended transaction hasn't committed yet. With {@code run()}
 * itself transactional, every assignment this same seed run had just "created" was invisible to its own
 * {@code payroll.sweep()} calls below - every lookup threw {@code ResourceNotFoundException}, silently
 * caught by {@code runSweep()}'s skip-and-continue loop, so every pass "succeeded" having ingested zero
 * credits. Retry-safety instead comes from two narrower things that don't fight {@code REQUIRES_NEW}: the
 * count-guard above (which refuses outright, loudly, rather than attempting a part-redo, if a company
 * phase or later has already run) and reuse-if-present lookups in {@link DevSeedReferenceData} for the
 * specific rows (reference data, the two admins) a failed attempt can otherwise leave behind before the
 * count-guard would ever trip.</p>
 *
 * <p><strong>Why the call order below is NOT simply "vacancies, then attendance, then payroll" (the 5
 * phases' own names).</strong> Two real, pre-existing gaps in {@code PayrollCreditSweepService.runSweep}
 * force every worker whose assignment ENDS (company-caused removal, trial-fail removal, system-driven
 * auto-exit/day-1-no-show) to have a sweep run against their backlog WHILE STILL ACTIVE, with the ending
 * itself deferred until afterward:</p>
 * <ol>
 *   <li>{@code runSweep()}'s outer loop only visits {@code VacancyAssignmentLookupService.findActiveAssignmentIds()}
 *   - the instant an assignment ends, {@code sweepAssignment} stops being called for it AT ALL, forever.
 *   Any days worked but never yet swept at that point are never credited - not skipped, not caught up
 *   later, simply lost. Ending an assignment before its first sweep (the naive "seed everything, then
 *   sweep once at the end" order this class used at first) would silently zero out every ended worker's
 *   entire backlog.</li>
 *   <li>The same filter means the in-method {@code forfeitHeldCredits} branch (gated on
 *   {@code !assignment.active()}) is itself unreachable through {@code runSweep()} once an assignment has
 *   actually ended, outside of a genuine concurrent-removal race. {@link DevSeedPayroll#forfeitMachineOperatorBTrial}
 *   calls the same real, already-correct {@link in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService#forfeitHeldCredits}
 *   method directly instead, as a narrow, deliberate workaround.</li>
 * </ol>
 * <p>Both are genuine production bugs (a worker legitimately let go before their next sweep run would
 * lose unpaid wages; an unpaid-trial failure can never resolve its HELD credit to FORFEITED through
 * normal operation) worth the developer's separate attention - flagged in the completion report, not
 * silently special-cased away. A trial's HELD -&gt; RELEASED transition has a similar timing constraint:
 * {@code isTrialPassed} is evaluated once per {@code sweepAssignment} call, so machine_operator_a's first
 * day must be swept in isolation (while still below the 2-day threshold) before the rest of his history
 * is seeded and swept again, or no HELD state would ever be observable at all. This also means
 * {@code closeOutMissedDays()} MUST run only after machine_operator_a's full history is seeded, never in
 * between his two halves or before either - {@code closeOutMissedDaysForAssignment} treats any
 * still-active assignment with zero (or a trailing gap of) attendance rows as a missed-day/day-1-no-show
 * candidate exactly like {@code warehouse_packer}'s genuine one, which would wrongly auto-end him mid-seed.</p>
 */
@Component
@Profile("seed")
public class DevDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);

    private final CompanyRepository companies;
    private final DevSeedReferenceData referenceData;
    private final DevSeedCompanies companiesAndWorkers;
    private final DevSeedVacancies vacancies;
    private final DevSeedAttendance attendance;
    private final DevSeedPayroll payroll;

    public DevDataSeeder(CompanyRepository companies, DevSeedReferenceData referenceData,
                         DevSeedCompanies companiesAndWorkers, DevSeedVacancies vacancies,
                         DevSeedAttendance attendance, DevSeedPayroll payroll) {
        this.companies = companies;
        this.referenceData = referenceData;
        this.companiesAndWorkers = companiesAndWorkers;
        this.vacancies = vacancies;
        this.attendance = attendance;
        this.payroll = payroll;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (companies.count() > 0) {
            log.warn("[dev-seed] Skipping: {} company row(s) already exist. This seeder refuses to run "
                    + "twice - wipe/recreate the local database and re-migrate first if you want a fresh dataset.",
                    companies.count());
            return;
        }

        log.info("[dev-seed] Starting dev data seed for Vacancy/Attendance/Payroll...");
        SeedContext ctx = new SeedContext();
        referenceData.seed(ctx);
        companiesAndWorkers.seed(ctx);
        vacancies.seedVacanciesAndAssignments(ctx);
        payroll.seedDeductions(ctx);

        attendance.seedMostAttendance(ctx);
        payroll.sweep(); // pass 1: credits everyone's backlog while still ACTIVE, incl. security_guard_c,
                          // loader_a, and machine_operator_b's single day (created HELD, trial not yet passed)

        vacancies.endSecurityGuardCRemoval(ctx);      // Vijay's 61 days already credited - safe to remove+refill now
        vacancies.endMachineOperatorBTrialFail(ctx);  // Sanjay's 1 HELD credit already exists - safe to remove now
        payroll.forfeitMachineOperatorBTrial(ctx);    // runSweep() can never reach Sanjay again post-removal - see class Javadoc

        attendance.seedMachineOperatorAFirstDay(ctx);
        payroll.sweep(); // pass 2: Ajay's single day, still below the 2-day trial threshold -> HELD

        attendance.seedMachineOperatorARemainder(ctx);
        payroll.sweep(); // pass 3: trial now passed -> releases Ajay's HELD day, credits the rest as OPEN

        // Only now does Ajay have a complete, gap-free history (Nov16-Dec10) - calling this any earlier
        // would have misread his not-yet-seeded days as a real gap and derived a spurious DAY1_NO_SHOW/
        // AUTO_EXIT_ABSENCE for him, exactly like warehouse_packer's genuine one (see class Javadoc).
        attendance.closeOutMissedDays(); // derives loader_a's auto-exit + warehouse_packer's day-1-no-show

        payroll.seedMonthClose(ctx);
        payroll.resolveOneAnomaly(ctx);
        log.info("[dev-seed] Done. {} companies, {} workers, {} vacancies, {} assignments seeded.",
                ctx.companies.size(), ctx.workers.size(), ctx.vacancies.size(), ctx.assignments.size());
    }
}
