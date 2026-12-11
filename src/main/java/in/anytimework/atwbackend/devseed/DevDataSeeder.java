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
        vacancies.seed(ctx);
        attendance.seed(ctx);
        payroll.seed(ctx);
        log.info("[dev-seed] Done. {} companies, {} workers, {} vacancies, {} assignments seeded.",
                ctx.companies.size(), ctx.workers.size(), ctx.vacancies.size(), ctx.assignments.size());
    }
}
