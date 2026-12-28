package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.vacancy.application.CreateVacancyCommand;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.application.VacancyRefillSignalService;
import in.anytimework.atwbackend.vacancy.application.VacancyService;
import in.anytimework.atwbackend.vacancy.application.VacancyView;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Dev-seed phase 3: 8 vacancies (all 4 {@link VacancyType} values, DRAFT and PUBLISHED, two different
 * assignment-ending edge cases) and every worker's assignment. Since payroll redesign step 1e every vacancy takes
 * its type's Pay Structure defaults ({@code payValues} empty) and publishing locks them in payroll; the seeder then
 * back-dates that lock to the vacancy's start date (see {@link #backDatePayTerms}). Split into
 * {@link #seedVacanciesAndAssignments} (create everything, end nothing) plus two separate ending methods the
 * orchestrator calls after the first payroll sweep, so the seeded history shows credits made while the workers were
 * still employed (and Sanjay's HELD trial credit) before they leave - see {@code DevDataSeeder}'s class Javadoc.
 *
 * <p><strong>Why some assignments are NOT created via the real {@code VacancyApplicationService.directAssign}.</strong>
 * That method always stamps "now" (its own injected {@code Clock}, with no caller-supplied override - see
 * {@code VacancyApplicationService.directAssign}'s own source), so every worker assigned through it would
 * show today as their join date even if their attendance history goes back months - a visibly
 * self-contradictory result ("60 days present, 0 days of tenure"). {@link #directAssignBackdated} mirrors
 * that method's exact validation and side effects (same order, same {@code headcountFilled}/
 * {@code firstApplicantAt} bookkeeping, same refill-signal close) but takes the assignment instant as a
 * parameter, so an "established" worker's join date can genuinely predate today. Workers meant to look
 * freshly hired still go through the real {@code directAssign} unmodified - no backdating needed there.</p>
 */
@Component
public class DevSeedVacancies {

    private static final Logger log = LoggerFactory.getLogger(DevSeedVacancies.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final List<String> SUNDAY_OFF = List.of("SUNDAY");

    private final VacancyService vacancyService;
    private final VacancyApplicationService vacancyApplicationService;
    private final VacancyRepository vacancyRepository;
    private final VacancyApplicationRepository vacancyApplicationRepository;
    private final VacancyRefillSignalService refillSignalService;
    private final JdbcTemplate jdbc;

    public DevSeedVacancies(VacancyService vacancyService, VacancyApplicationService vacancyApplicationService,
                            VacancyRepository vacancyRepository, VacancyApplicationRepository vacancyApplicationRepository,
                            VacancyRefillSignalService refillSignalService, JdbcTemplate jdbc) {
        this.vacancyService = vacancyService;
        this.vacancyApplicationService = vacancyApplicationService;
        this.vacancyRepository = vacancyRepository;
        this.vacancyApplicationRepository = vacancyApplicationRepository;
        this.refillSignalService = refillSignalService;
        this.jdbc = jdbc;
    }

    /**
     * Creates every vacancy and direct-assigns every worker - deliberately WITHOUT ending any of them
     * yet. {@code security_guard_c}'s company-caused removal and {@code machine_operator_b}'s trial-fail
     * removal are separate methods ({@link #endSecurityGuardCRemoval}/{@link #endMachineOperatorBTrialFail})
     * the orchestrator calls after the first payroll sweep (step 3 in {@code DevDataSeeder}).
     */
    public void seedVacanciesAndAssignments(SeedContext ctx) {
        seedSecurityGuardVacancy(ctx);
        seedHousekeepingVacancy(ctx);
        seedMasonVacancy(ctx);
        seedSiteSupervisorVacancy(ctx);
        seedMachineOperatorVacancy(ctx);
        seedDeliveryHelperDraftVacancy(ctx);
        seedWarehousePackerVacancy(ctx);
        seedLoaderVacancy(ctx);
        log.info("[dev-seed] {} vacancies and {} assignments ready", ctx.vacancies.size(), ctx.assignments.size());
    }

    /**
     * Step 3: Vijay (security_guard_c), who worked every day up to yesterday, is removed today, company-caused. The
     * full sweep later finds his assignment finished (his last employed day is yesterday) and settles it. Also fills
     * the slot this removal just freed with a brand-new hire via the real {@code directAssign} (genuinely joining
     * today, zero attendance yet) - deferred to here from {@link #seedSecurityGuardVacancy} since the slot is not open
     * until this removal runs.
     */
    public void endSecurityGuardCRemoval(SeedContext ctx) {
        UUID vacancyId = ctx.assignmentVacancy.get("security_guard_c");
        vacancyApplicationService.removeWorker(vacancyId, ctx.workers.get("security_guard_c"), null, null, true, ctx.superAdminId);

        var freshAssignment = vacancyApplicationService.directAssign(vacancyId, ctx.workers.get("security_guard_d"), ctx.superAdminId);
        ctx.assignments.put("security_guard_d", freshAssignment.id());
        ctx.assignmentVacancy.put("security_guard_d", vacancyId);
    }

    /**
     * Step 3: Sanjay (machine_operator_b) is let go today for performance, his 2-day unpaid trial not passed. The
     * first sweep has already saved his only day HELD; the full sweep finds the assignment finished, forfeits the HELD
     * credits (trial not passed) and settles it - no direct forfeit call is needed any more.
     */
    public void endMachineOperatorBTrialFail(SeedContext ctx) {
        vacancyApplicationService.removeWorker(ctx.assignmentVacancy.get("machine_operator_b"), ctx.workers.get("machine_operator_b"),
                WorkerRemovalReason.PERFORMANCE, 2, false, ctx.superAdminId);
    }

    // --- V1: BlueOak Security Guard - night shift, DAILY, removal + refill story -----------------

    private void seedSecurityGuardVacancy(SeedContext ctx) {
        CreateVacancyCommand command = new CreateVacancyCommand(
                ctx.companies.get("blueoak"), ctx.companyAddresses.get("blueoak"), ctx.designations.get("security_guard"),
                VacancyType.DAILY, 3, new BigDecimal("850.00"), // clears the step 1e minimum-wage check: 720/day x 1.1333 = 815.98
                LocalDate.of(2026, 10, 1), SEEDED_VACANCIES_END,
                LocalTime.of(22, 0), LocalTime.of(6, 0),
                30, true, false,
                SUNDAY_OFF, true, List.of(), // payValues: every Pay Structure default
                true, // transportSafetyConfirmed - required, this shift crosses the 22:00-06:00 night window
                null, null, false, true, null);
        UUID vacancyId = createAndPublish(ctx, "security_guard_night", command);

        Instant oct1 = atIst(LocalDate.of(2026, 10, 1));
        Instant oct15 = atIst(LocalDate.of(2026, 10, 15));
        assign(ctx, "security_guard_a", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("security_guard_a"), ctx.superAdminId, oct1));
        assign(ctx, "security_guard_b", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("security_guard_b"), ctx.superAdminId, oct15));
        assign(ctx, "security_guard_c", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("security_guard_c"), ctx.superAdminId, oct1));
        // Worker C works the full backdated history (seeded in DevSeedAttendance) then is removed TODAY,
        // company-caused - see endSecurityGuardCRemoval, called after the first sweep (that same method
        // also fills the freed slot with a brand-new hire, since the slot isn't open until then).
    }

    // --- V2: BlueOak Housekeeping - HOURLY, 1 month history ----------------------------------------

    private void seedHousekeepingVacancy(SeedContext ctx) {
        CreateVacancyCommand command = new CreateVacancyCommand(
                ctx.companies.get("blueoak"), ctx.companyAddresses.get("blueoak"), ctx.designations.get("housekeeping"),
                VacancyType.HOURLY, 2, new BigDecimal("95.00"),
                LocalDate.of(2026, 11, 1), SEEDED_VACANCIES_END,
                LocalTime.of(9, 0), LocalTime.of(18, 0),
                60, false, true,
                SUNDAY_OFF, true, List.of(), // payValues: every Pay Structure default
                false, null, null, false, false, null);
        UUID vacancyId = createAndPublish(ctx, "housekeeping", command);

        Instant nov1 = atIst(LocalDate.of(2026, 11, 1));
        assign(ctx, "housekeeping_a", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("housekeeping_a"), ctx.superAdminId, nov1));
        assign(ctx, "housekeeping_b", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("housekeeping_b"), ctx.superAdminId, nov1));
    }

    // --- V3: Shree Ram Mason Labourer - PIECE_RATE -------------------------------------------------

    private void seedMasonVacancy(SeedContext ctx) {
        CreateVacancyCommand command = new CreateVacancyCommand(
                ctx.companies.get("shreeram"), ctx.companyAddresses.get("shreeram"), ctx.designations.get("mason_labourer"),
                VacancyType.PIECE_RATE, 2, new BigDecimal("25.00"),
                LocalDate.of(2026, 10, 15), SEEDED_VACANCIES_END,
                LocalTime.of(8, 0), LocalTime.of(17, 0),
                45, true, false,
                SUNDAY_OFF, false, List.of(), // payValues: every Pay Structure default
                false, null, null, false, false, null);
        UUID vacancyId = createAndPublish(ctx, "mason_labourer", command);

        Instant oct15 = atIst(LocalDate.of(2026, 10, 15));
        assign(ctx, "mason_a", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("mason_a"), ctx.superAdminId, oct15));
        assign(ctx, "mason_b", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("mason_b"), ctx.superAdminId, oct15));
    }

    // --- V4: Shree Ram Site Supervisor - SALARY, longest history, month-close showcase -------------

    /**
     * Every seeded vacancy that has attendance ends on this date. The attendance runs up to yesterday, so the demo
     * stories (pending approvals, a forgotten check-out, units pending, the trial, the endings) only hold while
     * yesterday is before it; {@link DevDataSeeder} refuses to run after that (move this date forward then).
     */
    static final LocalDate SEEDED_VACANCIES_END = LocalDate.of(2027, 12, 31);

    /**
     * The seeded Salary rate. Payroll floors a Salary day at one day's minimum wage (skilled: Rs 900), i.e. a month at
     * Rs 900 x its calendar days (plan §2.3, CA item 18), so Rs 28,000 clears even a 31-day month (Rs 27,900): a full
     * month then pays exactly the salary, with no minimum-wage top-up hiding the Salary month formula.
     */
    static final BigDecimal SALARY_RATE = new BigDecimal("28000.00");

    private void seedSiteSupervisorVacancy(SeedContext ctx) {
        CreateVacancyCommand command = new CreateVacancyCommand(
                ctx.companies.get("shreeram"), ctx.companyAddresses.get("shreeram"), ctx.designations.get("site_supervisor"),
                VacancyType.SALARY, 1, SALARY_RATE,
                LocalDate.of(2026, 9, 15), SEEDED_VACANCIES_END,
                LocalTime.of(9, 0), LocalTime.of(18, 0),
                60, false, false,
                SUNDAY_OFF, false, List.of(), // payValues: every Pay Structure default
                false, null, null, false, true, null);
        UUID vacancyId = createAndPublish(ctx, "site_supervisor", command);

        Instant sep15 = atIst(LocalDate.of(2026, 9, 15));
        assign(ctx, "site_supervisor", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("site_supervisor"), ctx.superAdminId, sep15));
    }

    // --- V5: Apex Machine Operator - SALARY, unpaid trial (one pass, one fail) ----------------------

    private void seedMachineOperatorVacancy(SeedContext ctx) {
        CreateVacancyCommand command = new CreateVacancyCommand(
                ctx.companies.get("apex"), ctx.companyAddresses.get("apex"), ctx.designations.get("machine_operator"),
                VacancyType.SALARY, 2, SALARY_RATE,
                LocalDate.of(2026, 11, 16), SEEDED_VACANCIES_END,
                LocalTime.of(9, 0), LocalTime.of(18, 0),
                30, true, true,
                SUNDAY_OFF, false, List.of(), // payValues: every Pay Structure default
                false,
                2, null, false, // trialPeriodDays=2, UNPAID - drives the HELD/release/forfeit story
                true, null);
        UUID vacancyId = createAndPublish(ctx, "machine_operator", command);

        Instant nov16 = atIst(LocalDate.of(2026, 11, 16));
        // Worker B joins on the last working day before today (relative, not a fixed date, so his story stays
        // "one day worked, let go straight after" whenever the seeder runs), attends that one day only (seeded in
        // DevSeedAttendance), nowhere near the 2-day trial threshold, and is removed today - see
        // endMachineOperatorBTrialFail.
        Instant workerBJoins = atIst(ctx.lastWorkday());
        assign(ctx, "machine_operator_a", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("machine_operator_a"), ctx.superAdminId, nov16));
        assign(ctx, "machine_operator_b", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("machine_operator_b"), ctx.superAdminId, workerBJoins));
    }

    // --- V6: Metro Logistics Delivery Helper - stays DRAFT, never published, no workers --------------

    private void seedDeliveryHelperDraftVacancy(SeedContext ctx) {
        CreateVacancyCommand command = new CreateVacancyCommand(
                ctx.companies.get("metro"), ctx.companyAddresses.get("metro"), ctx.designations.get("delivery_helper"),
                VacancyType.DAILY, 2, new BigDecimal("650.00"),
                LocalDate.of(2027, 1, 15), LocalDate.of(2027, 7, 14),
                LocalTime.of(9, 0), LocalTime.of(17, 0),
                30, true, false,
                SUNDAY_OFF, true, List.of(), // payValues: every Pay Structure default
                false, null, null, false, false, null);
        VacancyView created = vacancyService.create(command);
        ctx.vacancies.put("delivery_helper_draft", created.id());
        // Deliberately never published - shows the DRAFT lifecycle state with zero downstream activity.
    }

    // --- V7: Metro Logistics Warehouse Packer - HOURLY, day-1 no-show edge case ----------------------

    private void seedWarehousePackerVacancy(SeedContext ctx) {
        CreateVacancyCommand command = new CreateVacancyCommand(
                ctx.companies.get("metro"), ctx.companyAddresses.get("metro"), ctx.designations.get("warehouse_packer"),
                VacancyType.HOURLY, 1, new BigDecimal("95.00"),
                LocalDate.of(2026, 12, 1), SEEDED_VACANCIES_END,
                LocalTime.of(9, 0), LocalTime.of(17, 0),
                30, false, false,
                SUNDAY_OFF, false, List.of(), // payValues: every Pay Structure default
                false, null, null, false, true, null);
        UUID vacancyId = createAndPublish(ctx, "warehouse_packer", command);

        // Backdated to a real past Monday with ZERO attendance ever recorded (see DevSeedAttendance,
        // which deliberately skips this worker) - the close-out inside the full sweep (runSweep) derives
        // DAY1_NO_SHOW on this exact date and ends the assignment; the same sweep then settles it with no credits.
        Instant dec7 = atIst(LocalDate.of(2026, 12, 7));
        assign(ctx, "warehouse_packer", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("warehouse_packer"), ctx.superAdminId, dec7));
    }

    // --- V8: Metro Logistics Loader - DAILY, 3-consecutive-absence auto-exit + a healthy contrast worker --

    private void seedLoaderVacancy(SeedContext ctx) {
        CreateVacancyCommand command = new CreateVacancyCommand(
                ctx.companies.get("metro"), ctx.companyAddresses.get("metro"), ctx.designations.get("loader"),
                VacancyType.DAILY, 2, new BigDecimal("850.00"), // 9 paid hours: 650/8 h x 9 x 1.1333 = 828.73 is the lowest passing rate
                LocalDate.of(2026, 11, 23), SEEDED_VACANCIES_END,
                LocalTime.of(8, 0), LocalTime.of(17, 0),
                30, true, false,
                SUNDAY_OFF, true, List.of(), // payValues: every Pay Structure default
                false, null, null, false, true, null);
        UUID vacancyId = createAndPublish(ctx, "loader", command);

        Instant nov23 = atIst(LocalDate.of(2026, 11, 23));
        assign(ctx, "loader_a", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("loader_a"), ctx.superAdminId, nov23));
        assign(ctx, "loader_b", vacancyId, directAssignBackdated(vacancyId, ctx.workers.get("loader_b"), ctx.superAdminId, nov23));
        // Worker A's attendance gap (seeded in DevSeedAttendance) triggers AUTO_EXIT_ABSENCE automatically
        // once the close-out inside the full sweep (runSweep) runs - no explicit removal call needed here. That
        // ending also decrements headcountFilled and (autoRefillEnabled=true, ample runway) raises a refill
        // signal on its own, through the same VacancyAssignmentEndingService path Vacancy itself uses.
    }

    // --- shared helpers --------------------------------------------------------------------------

    private UUID createAndPublish(SeedContext ctx, String key, CreateVacancyCommand command) {
        VacancyView created = vacancyService.create(command);
        vacancyService.publish(created.id());
        backDatePayTerms(created.id(), command.startDate());
        ctx.vacancies.put(key, created.id());
        return created.id();
    }

    /**
     * DEV-ONLY BACK-DATING (a direct SQL update; the real app never does this). Publishing locks the vacancy's pay
     * terms in payroll from the day it is published - today - and payroll refuses to credit any earlier day ("No
     * locked pay terms for this vacancy on ..."). Every seeded vacancy started weeks ago, so this moves the start of
     * that one lock period ({@code vacancy_pay_structure.effective_from}) back to the vacancy's start date, as if the
     * vacancy had been published then. A plain SQL update because the entity maps the column as never-updatable.
     * Only the PUBLISH period moves: since payroll redesign step 2e a vacancy can also have later MOVE and LOCK_BREAK
     * periods (a Super Admin's pay terms changes), and those keep their dates. Safe here: the vacancy was published a
     * moment ago, so its PUBLISH period is its only one and it has no credits yet; anything but exactly one row
     * updated means publishing didn't lock its pay terms.
     */
    private void backDatePayTerms(UUID vacancyId, LocalDate vacancyStartDate) {
        int updated = jdbc.update("UPDATE vacancy_pay_structure SET effective_from = ? "
                + "WHERE vacancy_id = ? AND change_kind = 'PUBLISH'", vacancyStartDate, vacancyId);
        if (updated != 1) {
            throw new IllegalStateException("Expected exactly one PUBLISH pay-terms period for vacancy " + vacancyId
                    + " right after publishing, found " + updated);
        }
    }

    private void assign(SeedContext ctx, String workerKey, UUID vacancyId, UUID applicationId) {
        ctx.assignments.put(workerKey, applicationId);
        ctx.assignmentVacancy.put(workerKey, vacancyId);
    }

    /**
     * Faithful copy of {@code VacancyApplicationService.directAssign}'s own validation and side effects
     * (same order: status check, open-slot check, duplicate-active-assignment check, headcountFilled
     * increment, firstApplicantAt-if-unset, refill-signal close) - see this class's own Javadoc for why
     * only the "now" instant needs to be a parameter here instead of the real clock.
     *
     * <p>Uses a plain {@code findById}, not the real method's {@code findByIdForUpdate}: that pessimistic
     * read demands a caller-managed transaction (confirmed by hitting exactly that
     * {@code TransactionRequiredException} first) because the lock is only meaningful if held across a
     * concurrent writer - this seeder runs single-threaded with nothing else writing to the database, so
     * the lock (and the transaction it requires) has nothing to protect against here.</p>
     */
    private UUID directAssignBackdated(UUID vacancyId, UUID workerId, UUID adminActorId, Instant assignedAt) {
        Vacancy vacancy = vacancyRepository.findById(vacancyId).orElseThrow();
        boolean isFirstEverAcceptedApplication = vacancy.getFirstApplicantAt() == null;
        VacancyApplication application = vacancyApplicationRepository.save(
                new VacancyApplication(vacancyId, workerId, adminActorId, assignedAt));
        vacancy.incrementHeadcountFilled();
        if (isFirstEverAcceptedApplication) {
            vacancy.markFirstApplicant(assignedAt);
        }
        vacancyRepository.save(vacancy);
        refillSignalService.closeOpenSignal(vacancyId);
        return application.getId();
    }

    /**
     * A backdated acceptance: 07:00 IST on {@code date}, before the first check-in of every seeded shift (the earliest
     * starts at 08:00), because a manual check-in may not be earlier than the acceptance (plan §18 AO-Q4). Day 1 is
     * then {@code date} itself for every seeded vacancy, the 22:00-06:00 one included.
     */
    private static Instant atIst(LocalDate date) {
        return date.atTime(7, 0).atZone(IST).toInstant();
    }
}
