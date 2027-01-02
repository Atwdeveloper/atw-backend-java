package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.payroll.application.CreateDeductionCommand;
import in.anytimework.atwbackend.payroll.application.DeductionService;
import in.anytimework.atwbackend.payroll.application.PayrollAnomalyService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeService;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeView;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Dev-seed phase 5: company deductions (created before any sweep and back-dated to each worker's first day, so the
 * credits really take them), the two payroll sweep passes (called by {@code DevDataSeeder} around the endings and
 * Ajay's remaining attendance - see that class's Javadoc for why), two companies' released and fully closed months,
 * and resolving exactly one auto-raised anomaly (leaving the rest open as a live worklist).
 *
 * <p>Credits are made only by the real sweep ({@link PayrollCreditSweepService}), which hands each finished day to
 * payroll's credit writer; this class never creates, releases or forfeits a credit itself.</p>
 *
 * <p>Anomalies: DEDUCTION_CAPPED is expected from security_guard_a's travel deduction (bigger than his daily cap).
 * MISSING_UAN / MISSING_ESIC are raised by the sweep only when a credit has EPF / ESIC lines (no seeded worker has a
 * UAN or ESIC number, a realistic state for a freshly onboarded workforce); MISSING_DOB never, as every seeded worker
 * has a date of birth. NEGATIVE_NET is deliberately not forced: the deduction walls exist precisely to keep net pay at
 * or above the minimum-wage floor, so triggering it would need an artificial, not a realistic, combination of
 * inputs. No OVERTIME credit exists (see {@link DevSeedAttendance}).</p>
 */
@Component
public class DevSeedPayroll {

    private static final Logger log = LoggerFactory.getLogger(DevSeedPayroll.class);

    private final DeductionService deductionService;
    private final DeductionTypeService deductionTypeService;
    private final PayrollCreditSweepService sweepService;
    private final PayrollMonthCloseService monthCloseService;
    private final PayrollAnomalyService anomalyService;
    private final PayrollAnomalyRepository anomalyRepository;
    private final JdbcTemplate jdbc;

    public DevSeedPayroll(DeductionService deductionService, DeductionTypeService deductionTypeService,
                          PayrollCreditSweepService sweepService, PayrollMonthCloseService monthCloseService,
                          PayrollAnomalyService anomalyService, PayrollAnomalyRepository anomalyRepository,
                          JdbcTemplate jdbc) {
        this.deductionService = deductionService;
        this.deductionTypeService = deductionTypeService;
        this.sweepService = sweepService;
        this.monthCloseService = monthCloseService;
        this.anomalyService = anomalyService;
        this.anomalyRepository = anomalyRepository;
        this.jdbc = jdbc;
    }

    /** Five deductions across two companies, each back-dated to the start of the worker's assignment. */
    public void seedDeductions(SeedContext ctx) {
        // The V71 seed types, by name (their ids are random per database).
        Map<String, UUID> type = deductionTypeService.list(null).stream()
                .collect(Collectors.toMap(DeductionTypeView::name, DeductionTypeView::id));
        createDeduction(ctx, "housekeeping_a", type.get("Accommodation"), "30.00", true,
                ctx.superAdminId, "Staff accommodation facility");

        createDeduction(ctx, "housekeeping_b", type.get("Food"), "50.00", false,
                ctx.superAdminId, "Canteen meal");

        // Deliberately larger than this worker's per-day deduction cap (his day's pay to the wallet less the
        // semi-skilled minimum-wage floor, roughly 850 - 720 = 130, and never more than half the day's pay), so his
        // first credit takes only part of it and raises DEDUCTION_CAPPED automatically; the rest comes out of his next
        // credits (carry forward, plan §18 AX).
        createDeduction(ctx, "security_guard_a", type.get("Travel"), "150.00", false,
                ctx.superAdminId, "One-time relocation travel cost");

        UUID customApproved = createDeduction(ctx, "mason_a", type.get("Custom"), "200.00", false,
                ctx.secondAdminId, "Tool replacement cost");
        deductionService.decide(customApproved, true, ctx.superAdminId);

        // Left PENDING_APPROVAL on purpose - a live "awaiting decision" worklist example.
        createDeduction(ctx, "mason_b", type.get("Custom"), "150.00", false,
                ctx.superAdminId, "Uniform replacement cost");
    }

    private UUID createDeduction(SeedContext ctx, String workerKey, UUID deductionTypeId,
                                 String amount, boolean recurring, UUID requestedByAdminId, String reason) {
        UUID assignmentId = ctx.assignments.get(workerKey);
        UUID deductionId = deductionService.create(new CreateDeductionCommand(assignmentId, deductionTypeId,
                new BigDecimal(amount), recurring, null, null, requestedByAdminId, reason)).id();
        backDateToAssignmentStart(deductionId, assignmentId);
        return deductionId;
    }

    /**
     * DEV-ONLY BACK-DATING (a direct SQL update; the real app never does this, and refuses a start before today).
     * Payroll takes a deduction only into credits dated on or after its {@code deduct_from} (plan §18 AX). The seeder
     * creates its deductions today for work done weeks ago, so this moves {@code worker_deduction.created_at} back to
     * the moment the worker's assignment started and {@code deduct_from} to that India date, as if the deduction had
     * been set up on their first day.
     */
    private void backDateToAssignmentStart(UUID deductionId, UUID vacancyApplicationId) {
        int updated = jdbc.update("UPDATE worker_deduction wd SET created_at = va.responded_at, "
                + "deduct_from = (va.responded_at AT TIME ZONE 'Asia/Kolkata')::date "
                + "FROM vacancy_application va WHERE va.id = ? AND wd.id = ?", vacancyApplicationId, deductionId);
        if (updated != 1) {
            throw new IllegalStateException("Could not back-date deduction " + deductionId);
        }
    }

    /**
     * Step 2: the first sweep, one seeded assignment at a time ({@code sweepOne}). Deliberately NOT {@code runSweep()}:
     * that first closes out missed days (every working day up to yesterday with no attendance becomes an absence),
     * and the rest of Ajay's history isn't seeded yet - it would mark their days absent and auto-exit them after
     * three. {@code sweepOne} only credits what is on record: it reports the first day still missing or unfinished and
     * carries on past it (a Salary week-off after a working day with no row yet waits too). So this pass credits most
     * of the history the events left behind and saves Ajay's day 1 and Sanjay's only day HELD (their unpaid 2-day
     * trial isn't passed yet). Expected waiting: Ajay (the rest of their attendance), loader_a and warehouse_packer
     * (their gaps, closed out in step 6) and the three deliberately unfinished items (see {@link #runFullSweep}).
     */
    public void sweepEachAssignment(SeedContext ctx) {
        int days = 0;
        int credits = 0;
        int settled = 0;
        int problems = 0;
        List<String> waiting = new ArrayList<>();
        for (Map.Entry<String, UUID> assignment : new TreeMap<>(ctx.assignments).entrySet()) {
            String worker = assignment.getKey();
            try {
                var outcome = sweepService.sweepOne(assignment.getValue());
                days += outcome.daysProcessed();
                credits += outcome.creditsCreated();
                settled += outcome.settled() ? 1 : 0;
                if (outcome.waiting() != null) {
                    waiting.add(worker + " from " + outcome.waiting().date() + " (" + outcome.waiting().reason() + ")");
                }
            } catch (ApplicationException e) {
                problems++;
                log.warn("[dev-seed]   problem: {} - {}", worker, e.getMessage());
            } catch (RuntimeException e) {
                problems++;
                log.error("[dev-seed]   problem: {} - unexpected error", worker, e);
            }
        }
        log.info("[dev-seed] Sweep pass 1 (sweepOne per assignment, no close-out): {} assignments, {} days processed, "
                        + "{} credits created, {} settled, {} problems, {} waiting; {} credits now HELD (unpaid trials)",
                ctx.assignments.size(), days, credits, settled, problems, waiting.size(), countCreditsWithStatus("HELD"));
        waiting.forEach(entry -> log.info("[dev-seed]   waiting: {}", entry));
    }

    /**
     * Steps 5 and 6: the real sweep, exactly as production runs it. {@code runSweep()} first closes out missed days
     * (here: loader_a's three absences and auto-exit, warehouse_packer's day-1 no-show), then sweeps every assignment
     * not yet settled: it releases Ajay's HELD day (his trial is passed now) and credits his remaining days, forfeits
     * Sanjay's HELD credits, credits whatever is left, and settles the finished assignments (security_guard_c,
     * machine_operator_b, loader_a, warehouse_packer). Expected waiting, all deliberate: security_guard_b (forgotten
     * check-out awaiting approval), housekeeping_b (entry awaiting approval), mason_b (units awaiting approval).
     */
    public void runFullSweep(SeedContext ctx) {
        var result = sweepService.runSweep();
        log.info("[dev-seed] Sweep pass 2 (runSweep): {} absences recorded by the close-out, {} assignments visited, "
                        + "{} days processed, {} credits created, {} assignments settled, {} problems, {} waiting",
                result.absencesRecorded(), result.assignmentsVisited(), result.daysProcessed(), result.creditsCreated(),
                result.assignmentsSettled(), result.problemCount(), result.waitingCount());
        Map<UUID, String> workers = workerKeysByAssignment(ctx);
        for (var problem : result.problems()) {
            log.warn("[dev-seed]   problem: {} - {}", nameOf(workers, problem.vacancyApplicationId()), problem.message());
        }
        for (var entry : result.waiting()) {
            log.info("[dev-seed]   waiting: {} from {} ({})", nameOf(workers, entry.vacancyApplicationId()), entry.date(),
                    entry.reason());
        }
    }

    /**
     * Step 7 (payroll redesign step 1i): Shree Ram's September to November 2026 are released and fully closed, and
     * BlueOak's November is released only, so the screens show a released month still waiting for its full close.
     * Apex and Metro stay open, so their Salary pay shows Pending. The System does each step (no admin), as the nightly
     * job's release on billing day does.
     */
    public void seedMonthClose(SeedContext ctx) {
        releaseAndCloseFully(ctx.companies.get("shreeram"), YearMonth.of(2026, 9));
        releaseAndCloseFully(ctx.companies.get("shreeram"), YearMonth.of(2026, 10));
        releaseAndCloseFully(ctx.companies.get("shreeram"), YearMonth.of(2026, 11));
        release(ctx.companies.get("blueoak"), YearMonth.of(2026, 11));
        // Apex and Metro are deliberately left open: not every company releases its month promptly.
    }

    /** Releases the month (closes its earnings; its Pending Salary pay becomes Released). */
    private void release(UUID companyId, YearMonth month) {
        PayrollMonthCloseView released = monthCloseService.closeEarnings(companyId, month, null);
        log.info("[dev-seed] Released {} for company {}: {} credit(s)", month, companyId, released.creditsReleased());
    }

    private void releaseAndCloseFully(UUID companyId, YearMonth month) {
        release(companyId, month);
        monthCloseService.closeFully(companyId, month, null);
        log.info("[dev-seed] Fully closed {} for company {}", month, companyId);
    }

    /** Step 8: resolves exactly one auto-raised anomaly so the UI shows both a resolved example and a non-empty open worklist. */
    public void resolveOneAnomaly(SeedContext ctx) {
        // A MONTH_NET_NEGATIVE resolves by itself and refuses a hand resolve (422, plan §18 AS-62): skip it.
        List<PayrollAnomaly> open = anomalyRepository.findAll().stream()
                .filter(a -> !a.isResolved() && a.getAnomalyType() != PayrollAnomalyType.MONTH_NET_NEGATIVE)
                .toList();
        if (open.isEmpty()) {
            log.warn("[dev-seed] No anomalies were raised by the sweep, so none was resolved - unexpected but not fatal.");
            return;
        }
        PayrollAnomaly first = open.get(0);
        anomalyService.resolve(first.getId(), ctx.secondAdminId, "Dev seed: reviewed and resolved for demo purposes.");
        log.info("[dev-seed] Resolved 1 of {} anomalies raised by the sweep ({}); {} left open",
                open.size(), first.getAnomalyType(), open.size() - 1);
    }

    /**
     * Logs what the seed ended with, so the demo states can be checked at a glance: each seeded worker's credits by
     * status (expect no HELD left, Sanjay's FORFEITED), which assignments the sweep settled, and site_supervisor's
     * November 2026 Salary month (one Salary-day credit for every calendar day, week-offs included). Reads the tables
     * directly (dev-only SQL). A failure here only logs a warning: everything is already saved by now.
     */
    public void logOutcome(SeedContext ctx) {
        try {
            Map<UUID, String> workers = workerKeysByAssignment(ctx);
            Map<String, Map<String, Long>> creditsByWorker = new TreeMap<>();
            for (Map<String, Object> row : jdbc.queryForList("SELECT vacancy_application_id, status, count(*) AS credits "
                    + "FROM payroll_credit GROUP BY vacancy_application_id, status")) {
                creditsByWorker.computeIfAbsent(nameOf(workers, row.get("vacancy_application_id")), k -> new TreeMap<>())
                        .put(String.valueOf(row.get("status")), ((Number) row.get("credits")).longValue());
            }
            creditsByWorker.forEach((worker, counts) -> log.info("[dev-seed]   {}: credits {}", worker, counts));

            List<String> settled = jdbc.queryForList("SELECT id FROM vacancy_application WHERE payroll_settled_at IS NOT NULL")
                    .stream().map(row -> nameOf(workers, row.get("id"))).sorted().toList();
            log.info("[dev-seed]   payroll settled for: {}", settled);

            YearMonth month = YearMonth.of(2026, 11);
            Map<String, Object> salary = jdbc.queryForMap("SELECT count(*) AS days, COALESCE(sum(c.gross_amount), 0) AS gross, "
                            + "COALESCE(sum(c.min_wage_top_up), 0) AS top_up, COALESCE(sum((SELECT sum(e.amount) "
                            + "FROM payroll_credit_earning e WHERE e.payroll_credit_id = c.id AND e.inside_pay_rate)), 0) AS inside "
                            + "FROM payroll_credit c WHERE c.vacancy_application_id = ? AND c.credit_type = 'SALARY_DAY' "
                            + "AND c.credit_date BETWEEN ? AND ?",
                    ctx.assignments.get("site_supervisor"), month.atDay(1), month.atEndOfMonth());
            log.info("[dev-seed]   site_supervisor {}: {} Salary-day credits for its {} calendar days; inside the pay "
                            + "rate {} (the rate is {} a month), minimum-wage top-up {}, gross {} (gross adds the "
                            + "Benefits paid on top of the rate)",
                    month, salary.get("days"), month.lengthOfMonth(), money(salary.get("inside")),
                    DevSeedVacancies.SALARY_RATE, money(salary.get("top_up")), money(salary.get("gross")));
        } catch (RuntimeException e) {
            log.warn("[dev-seed] Could not summarise the seeded payroll: {}", e.toString());
        }
    }

    private static BigDecimal money(Object amount) {
        return ((BigDecimal) amount).setScale(2, RoundingMode.HALF_UP);
    }

    private int countCreditsWithStatus(String status) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_credit WHERE status = ?", Integer.class, status);
        return count == null ? 0 : count;
    }

    /** Assignment id -> the seed's worker key, so the log names "loader_a" instead of a UUID. */
    private static Map<UUID, String> workerKeysByAssignment(SeedContext ctx) {
        Map<UUID, String> byAssignment = new HashMap<>();
        ctx.assignments.forEach((worker, assignmentId) -> byAssignment.put(assignmentId, worker));
        return byAssignment;
    }

    private static String nameOf(Map<UUID, String> workers, Object assignmentId) {
        return workers.getOrDefault(assignmentId, String.valueOf(assignmentId));
    }
}
