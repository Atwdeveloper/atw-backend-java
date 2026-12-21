package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.attendance.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.payroll.application.CreateDeductionCommand;
import in.anytimework.atwbackend.payroll.application.DeductionService;
import in.anytimework.atwbackend.payroll.application.PayrollAnomalyService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeService;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeView;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Dev-seed phase 5: company deductions (created BEFORE any sweep so they are actually applied at
 * ingestion, not retroactively), the payroll sweep (called multiple times by {@code DevDataSeeder},
 * interleaved with specific attendance/ending steps - see that class's own Javadoc for exactly why),
 * two companies' month-close history, and resolving exactly one auto-raised anomaly (leaving the rest
 * open as a live worklist).
 *
 * <p>Two anomaly types are deliberately NOT forced: OVERTIME credits don't exist in this seed at all
 * (see {@link DevSeedAttendance}'s own Javadoc), and NEGATIVE_NET is fundamentally hard to trigger
 * reliably because the per-day deduction cap is specifically designed to keep net pay at/above the
 * minimum-wage floor - engineering around that protection would need an artificial combination of
 * inputs, not a realistic one. MISSING_UAN/MISSING_ESIC need no deliberate setup at all: no worker this
 * seeder creates ever has UAN/ESIC submitted (a separate, not-yet-built-into-this-seed submission flow -
 * see {@code WorkerStatutoryDetailService}), which is itself a realistic state for a freshly onboarded
 * workforce, so the sweep raises them automatically on first ingestion.</p>
 */
@Component
public class DevSeedPayroll {

    private static final Logger log = LoggerFactory.getLogger(DevSeedPayroll.class);

    private final DeductionService deductionService;
    private final DeductionTypeService deductionTypeService;
    private final PayrollCreditSweepService sweepService;
    private final PayrollCreditIngestionService ingestionService;
    private final PayrollMonthCloseService monthCloseService;
    private final PayrollAnomalyService anomalyService;
    private final PayrollAnomalyRepository anomalyRepository;

    public DevSeedPayroll(DeductionService deductionService, DeductionTypeService deductionTypeService,
                          PayrollCreditSweepService sweepService,
                          PayrollCreditIngestionService ingestionService, PayrollMonthCloseService monthCloseService,
                          PayrollAnomalyService anomalyService, PayrollAnomalyRepository anomalyRepository) {
        this.deductionService = deductionService;
        this.deductionTypeService = deductionTypeService;
        this.sweepService = sweepService;
        this.ingestionService = ingestionService;
        this.monthCloseService = monthCloseService;
        this.anomalyService = anomalyService;
        this.anomalyRepository = anomalyRepository;
    }

    public void seedDeductions(SeedContext ctx) {
        // The V71 seed types, by name (their ids are random per database).
        Map<String, UUID> type = deductionTypeService.list(null).stream()
                .collect(Collectors.toMap(DeductionTypeView::name, DeductionTypeView::id));
        deductionService.create(new CreateDeductionCommand(ctx.companies.get("blueoak"), ctx.workers.get("housekeeping_a"),
                ctx.assignments.get("housekeeping_a"), type.get("Accommodation"), new BigDecimal("30.00"),
                true, ctx.superAdminId, "Staff accommodation facility"));

        deductionService.create(new CreateDeductionCommand(ctx.companies.get("blueoak"), ctx.workers.get("housekeeping_b"),
                ctx.assignments.get("housekeeping_b"), type.get("Food"), new BigDecimal("50.00"),
                false, ctx.superAdminId, "Canteen meal"));

        // Deliberately exceeds this worker's per-day cap (gross 800, unskilled... semiskilled floor 720,
        // cap = min(800-720, 50%*800) = 80) - raises DEDUCTION_CAPPED automatically on ingestion.
        deductionService.create(new CreateDeductionCommand(ctx.companies.get("blueoak"), ctx.workers.get("security_guard_a"),
                ctx.assignments.get("security_guard_a"), type.get("Travel"), new BigDecimal("150.00"),
                false, ctx.superAdminId, "One-time relocation travel cost"));

        UUID customApproved = deductionService.create(new CreateDeductionCommand(ctx.companies.get("shreeram"),
                ctx.workers.get("mason_a"), ctx.assignments.get("mason_a"), type.get("Custom"), new BigDecimal("200.00"),
                false, ctx.secondAdminId, "Tool replacement cost")).id();
        deductionService.decide(customApproved, true, ctx.superAdminId);

        // Left PENDING_APPROVAL on purpose - a live "awaiting decision" worklist example.
        deductionService.create(new CreateDeductionCommand(ctx.companies.get("shreeram"), ctx.workers.get("mason_b"),
                ctx.assignments.get("mason_b"), type.get("Custom"), new BigDecimal("150.00"),
                false, ctx.superAdminId, "Uniform replacement cost"));
    }

    /**
     * One sweep pass, called multiple times by {@code DevDataSeeder} at specific points in the lifecycle
     * timeline rather than once/twice at the very end - see that class's own Javadoc for why ending an
     * assignment (removal, auto-exit, day-1-no-show) before its backlog is ever swept would otherwise
     * lose that backlog's credits permanently ({@code PayrollCreditSweepService.runSweep} only ever visits
     * still-ACTIVE assignments).
     */
    public void sweep() {
        int credited = sweepService.runSweep();
        log.info("[dev-seed] Payroll sweep pass ingested {} credits", credited);
    }

    /**
     * Directly forfeits machine_operator_b's (Sanjay's) single HELD trial credit, bypassing
     * {@code runSweep()} entirely. This is the one place this seeder calls a business method the real
     * sweep orchestrator cannot itself reach after the fact: {@code runSweep()}'s outer loop only visits
     * {@code findActiveAssignmentIds()}, which already excludes Sanjay's assignment the instant
     * {@code removeWorker} ends it - so once he's removed, no further {@code runSweep()} call will ever
     * invoke {@code sweepAssignment} for him again, and the forfeit branch inside it (gated on
     * {@code !assignment.active()}) is consequently unreachable through the normal entry point outside of
     * a genuine race (a concurrent removal landing between the active-id fetch and that one id's
     * processing). {@link PayrollCreditIngestionService#forfeitHeldCredits} itself is real, already-correct,
     * idempotent business logic - calling it directly here invokes exactly what {@code sweepAssignment}
     * would have done had it been reachable, it does not invent any new rule. This is a genuine,
     * pre-existing gap in the production sweep (not a seed-data artifact) worth the developer's attention
     * separately from this seeding task - see the completion report for details.
     */
    public void forfeitMachineOperatorBTrial(SeedContext ctx) {
        ingestionService.forfeitHeldCredits(ctx.assignments.get("machine_operator_b"));
        log.info("[dev-seed] Directly forfeited machine_operator_b's HELD trial credit (runSweep can no longer reach it - see Javadoc)");
    }

    public void seedMonthClose(SeedContext ctx) {
        closeMonth(ctx.companies.get("shreeram"), YearMonth.of(2026, 9));
        closeMonth(ctx.companies.get("shreeram"), YearMonth.of(2026, 10));
        closeMonth(ctx.companies.get("shreeram"), YearMonth.of(2026, 11));
        closeMonth(ctx.companies.get("blueoak"), YearMonth.of(2026, 11));
        // Apex and Metro deliberately left fully OPEN/un-closed - not every company closes books promptly.
    }

    private void closeMonth(UUID companyId, YearMonth yearMonth) {
        monthCloseService.closeEarnings(companyId, yearMonth);
        monthCloseService.closeFully(companyId, yearMonth);
        log.info("[dev-seed] Closed {} for company {}", yearMonth, companyId);
    }

    /** Resolves exactly one auto-raised anomaly so the UI shows both a resolved example and a non-empty open worklist. */
    public void resolveOneAnomaly(SeedContext ctx) {
        List<PayrollAnomaly> anomalies = anomalyRepository.findAll();
        if (!anomalies.isEmpty()) {
            PayrollAnomaly first = anomalies.get(0);
            anomalyService.resolve(first.getId(), ctx.secondAdminId, "Dev seed: reviewed and resolved for demo purposes.");
            log.info("[dev-seed] Resolved 1 of {} anomalies raised by the sweep; {} left open", anomalies.size(), anomalies.size() - 1);
        } else {
            log.warn("[dev-seed] No anomalies were raised by the sweep - unexpected but not fatal.");
        }
    }
}
