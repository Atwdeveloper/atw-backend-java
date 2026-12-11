package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.attendance.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.payroll.application.CreateDeductionCommand;
import in.anytimework.atwbackend.payroll.application.DeductionService;
import in.anytimework.atwbackend.payroll.application.DeductionView;
import in.anytimework.atwbackend.payroll.application.PayrollAnomalyService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.domain.DeductionType;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Dev-seed phase 5, final: company deductions (created BEFORE the sweep so they are actually applied
 * at ingestion, not retroactively), the one and only payroll sweep, two companies' month-close history,
 * and resolving exactly one auto-raised anomaly (leaving the rest open as a live worklist).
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
    private final PayrollCreditSweepService sweepService;
    private final PayrollMonthCloseService monthCloseService;
    private final PayrollAnomalyService anomalyService;
    private final PayrollAnomalyRepository anomalyRepository;

    public DevSeedPayroll(DeductionService deductionService, PayrollCreditSweepService sweepService,
                          PayrollMonthCloseService monthCloseService, PayrollAnomalyService anomalyService,
                          PayrollAnomalyRepository anomalyRepository) {
        this.deductionService = deductionService;
        this.sweepService = sweepService;
        this.monthCloseService = monthCloseService;
        this.anomalyService = anomalyService;
        this.anomalyRepository = anomalyRepository;
    }

    public void seed(SeedContext ctx) {
        seedDeductions(ctx);

        int credited = sweepService.runSweep();
        log.info("[dev-seed] First payroll sweep ingested {} credits", credited);
        // Idempotent safety net - a day the first pass left unsettled for any transient reason gets a
        // second chance; already-ingested days are a no-op the second time (unique per assignment+date+type).
        int creditedAgain = sweepService.runSweep();
        log.info("[dev-seed] Second payroll sweep pass ingested {} additional credits", creditedAgain);

        seedMonthClose(ctx);
        resolveOneAnomaly(ctx);
    }

    private void seedDeductions(SeedContext ctx) {
        deductionService.create(new CreateDeductionCommand(ctx.companies.get("blueoak"), ctx.workers.get("housekeeping_a"),
                ctx.assignments.get("housekeeping_a"), DeductionType.ACCOMMODATION, new BigDecimal("30.00"),
                true, ctx.superAdminId, "Staff accommodation facility"));

        deductionService.create(new CreateDeductionCommand(ctx.companies.get("blueoak"), ctx.workers.get("housekeeping_b"),
                ctx.assignments.get("housekeeping_b"), DeductionType.FOOD, new BigDecimal("50.00"),
                false, ctx.superAdminId, "Canteen meal"));

        // Deliberately exceeds this worker's per-day cap (gross 800, unskilled... semiskilled floor 720,
        // cap = min(800-720, 50%*800) = 80) - raises DEDUCTION_CAPPED automatically on ingestion.
        deductionService.create(new CreateDeductionCommand(ctx.companies.get("blueoak"), ctx.workers.get("security_guard_a"),
                ctx.assignments.get("security_guard_a"), DeductionType.TRAVEL, new BigDecimal("150.00"),
                false, ctx.superAdminId, "One-time relocation travel cost"));

        UUID customApproved = deductionService.create(new CreateDeductionCommand(ctx.companies.get("shreeram"),
                ctx.workers.get("mason_a"), ctx.assignments.get("mason_a"), DeductionType.CUSTOM, new BigDecimal("200.00"),
                false, ctx.secondAdminId, "Tool replacement cost")).id();
        deductionService.decide(customApproved, true, ctx.superAdminId);

        // Left PENDING_APPROVAL on purpose - a live "awaiting decision" worklist example.
        deductionService.create(new CreateDeductionCommand(ctx.companies.get("shreeram"), ctx.workers.get("mason_b"),
                ctx.assignments.get("mason_b"), DeductionType.CUSTOM, new BigDecimal("150.00"),
                false, ctx.superAdminId, "Uniform replacement cost"));
    }

    private void seedMonthClose(SeedContext ctx) {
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
    private void resolveOneAnomaly(SeedContext ctx) {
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
