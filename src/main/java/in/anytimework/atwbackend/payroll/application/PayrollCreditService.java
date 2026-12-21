package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateSummary;
import in.anytimework.atwbackend.payroll.application.PayrollSplitCalculator.ComponentSplit;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutoryLookup;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutorySwitches;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayComponentLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.LegacyStatutoryRate;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.payroll.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditDeduction;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerStatutorySummary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The per-credit payroll computation engine - governing spec Sec 9 (Payroll engine) in full, plus the
 * Sec 2 (Salary structure) and Sec 3 (Statutory engine) formulas it depends on (see
 * {@link PayrollSplitCalculator} for the pure arithmetic this class only ORCHESTRATES: resolving the
 * designation/minimum-wage/rate inputs, calling that class, then applying deductions, statutory caps, and
 * the anomaly worklist).
 *
 * <p><strong>Implements {@link PayrollCreditIngestionService} - this module's one cross-module entry
 * point, deliberately NEVER a direct dependency on {@code vacancy.application.lookup}/{@code
 * attendance.application.lookup} itself.</strong> {@code vacancy.application.VacancyService} already
 * depends on THIS module ({@link PayrollSettingLookup}/{@link PayrollRateLookupService}/{@link PayComponentLookupService}), and {@code
 * attendance.application.AttendanceService}/{@code AttendanceSettingService} already depend on it too (for
 * {@link PayrollSettingLookup}) - a reverse edge either way would form a forbidden Spring Modulith
 * CYCLE, confirmed by actually trying it and watching {@code ModularityTests} fail with exactly that cycle
 * (payroll -&gt; vacancy -&gt; payroll, AND payroll -&gt; attendance -&gt; payroll), not guessed. This is
 * the SAME boundary {@code DeductionService}'s own Javadoc documents hitting for the vacancy module - this
 * class hits it a second time, for BOTH vacancy and attendance at once, and resolves it the identical way:
 * the CALLER ({@code attendance.application.PayrollCreditSweepService}, the one place in this codebase
 * that already legally depends on both modules at once) resolves every cross-module fact into a plain
 * {@link PayrollIngestionRequest} before calling in - see that record's own Javadoc for the full
 * reasoning and why it is not a redundant duplication of {@code VacancyAssignmentSummary}/{@code
 * AttendanceFactSummary}.</p>
 *
 * <p><strong>PIECE_RATE credit generation</strong> - wired end-to-end: the attendance module captures an
 * admin-recorded, maker-checker-approved units-completed count per day ({@code
 * attendance.application.ManualAttendanceService#recordUnitsCompleted}/{@code #approveUnits}), the sweep
 * orchestrator gates a PIECE_RATE day on that approval the same way it gates an ordinary day on check-out
 * (see {@code PayrollCreditSweepService}'s own Javadoc), and this class resolves gross earning as
 * {@code unitsCompleted * payRate}, topped up to the minimum-wage floor (prorated to actual worked minutes,
 * same formula HOURLY uses) BEFORE the split - see {@link #resolveNonSalaryGrossEarning}/
 * {@link PayrollSplitCalculator#splitLowEarning} (Sec 2.2's "low-earning day" formula, used for EVERY
 * PIECE_RATE credit, not only a per-day-conditional "low" case - the only PIECE_RATE-specific split formula
 * this codebase has, so treated as PIECE_RATE's one and only split rule; flagged as an interpretation, not a
 * literal spec quote, since the source document never explicitly reconciles a "high-earning" piece-rate day
 * against a separate formula).
 *
 * <p><strong>{@link CreditType#TRIAL}'s Sec 5.5 paid/unpaid-trial rule</strong> - also wired: a credit
 * computed while an UNPAID trial ({@code trialPeriodPaid == false}) has not yet passed (per {@code
 * attendance.application.AttendanceService#isTrialPassed}'s own actual-worked-time logic, re-evaluated
 * fresh every sweep run - never the calendar-based {@link #isWithinTrialWindow} LABEL) is computed and
 * saved in full, but {@link PayrollCreditStatus#HELD} rather than immediately payable - released to
 * {@code OPEN} the moment the trial passes, or {@link PayrollCreditStatus#FORFEITED} if the assignment ends
 * first without passing. A PAID trial ({@code trialPeriodPaid == true}) never holds anything - the worker
 * is paid as an ordinary credit throughout, merely LABELED {@code TRIAL} while within the calendar window.
 * See {@link PayrollCreditStatus#HELD}'s own Javadoc for the full state machine.
 *
 * <p><strong>Scope boundary - still explicitly deferred</strong>:
 * <ul>
 *   <li>{@link CreditType#CORRECTION}/{@link CreditType#FESTIVAL} - seeded, unwired (see
 *       {@link CreditType}'s own Javadoc).</li>
 *   <li>Gratuity's held-pool/eligibility-period/exit-payout lifecycle (Sec 3.4) - only the flat per-credit
 *       accrual line, uncapped, same as {@code VacancyCostCalculator}'s own existing precedent.</li>
 *   <li>Section 192 income tax (Sec 3.7) - explicitly out of scope per the spec's own words.</li>
 *   <li>Wallet crediting (Sec 11) and billing/invoicing (Sec 10) - neither module exists yet; see
 *       {@code PayrollCreditStatus#PENDING_WALLET_CREDIT}.</li>
 * </ul></p>
 *
 * <p><strong>Running monthly PF cap (Sec 3.2/3.3) - EMPLOYEE PF ONLY.</strong> Confirmed against the
 * worked example (1,750 already deducted this month, a credit that would deduct 200 instead deducts only
 * 50): employer PF/ESIC (both sides) and gratuity are each a flat, UNCAPPED percentage of the statutory
 * base every credit - no running-total query for them at all. Only employee PF is capped, against
 * {@code PF_WAGE_CEILING * EMPLOYEE_PF_PERCENT} (Rs 1,800/month today), tracked via
 * {@link PayrollCreditRepository#sumEmployeePf} - worker-level, "across all companies" (Sec 3's own
 * opening paragraph), never company-scoped.</p>
 *
 * <p><strong>Statutory base - "basic only"</strong>, doubly confirmed by the Sec 2.1 AND Sec 2.3 worked
 * examples (both compute PF/ESIC/gratuity strictly against Basic). Sec 3.1/3.6's own checkbox matrices are
 * corrupted/illegible in the source document, so this reading is hardcoded rather than built as a fake,
 * empty-looking configuration UI. <em>CA to confirm: ESIC on basic assumes HRA and conveyance are excluded
 * components</em> - the spec's own hedge, repeated verbatim. Sec 2.4's 50%-wage-test add-back is layered
 * on top via {@link PayrollSplitCalculator#statutoryBase}.</p>
 */
@Service
public class PayrollCreditService implements PayrollCreditIngestionService {

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal SIXTY = BigDecimal.valueOf(60);
    private static final Set<String> ALLOWED_SORT = Set.of("creditDate", "creditType", "status", "netAmount", "createdAt");

    /** A purely internal mirror of {@code vacancy.domain.VacancyType}'s four values - deliberately NOT that type itself (see class Javadoc on why this module never references it). Parsed once from {@link PayrollIngestionRequest#vacancyType()}. */
    private enum RequestVacancyType { SALARY, DAILY, HOURLY, PIECE_RATE }

    private final PayrollCreditRepository payrollCredits;
    private final PayrollAnomalyRepository anomalies;
    private final PayrollCreditDeductionRepository creditDeductions;
    private final DeductionBreakdownResolver deductionBreakdown;
    private final DeductionLookupService deductionLookup;
    private final DesignationLookupService designationLookup;
    private final CompanyLookupService companyLookup;
    private final MinimumWageRateLookupService minimumWageRateLookup;
    private final PayrollRateLookupService payrollRateLookup;
    private final PayrollSettingLookup payrollSettingLookup;
    private final DesignationStatutoryLookup designationStatutoryLookup;
    private final PayComponentLookupService payComponentLookup;
    private final WorkerLookupService workerLookup;
    private final Clock clock;

    public PayrollCreditService(PayrollCreditRepository payrollCredits, PayrollAnomalyRepository anomalies,
                                DeductionLookupService deductionLookup, DesignationLookupService designationLookup,
                                CompanyLookupService companyLookup, MinimumWageRateLookupService minimumWageRateLookup,
                                PayrollRateLookupService payrollRateLookup, PayrollSettingLookup payrollSettingLookup,
                                DesignationStatutoryLookup designationStatutoryLookup,
                                PayComponentLookupService payComponentLookup,
                                WorkerLookupService workerLookup, Clock clock, PayrollCreditDeductionRepository creditDeductions,
                                DeductionBreakdownResolver deductionBreakdown) {
        this.payrollCredits = payrollCredits;
        this.anomalies = anomalies;
        this.deductionLookup = deductionLookup;
        this.designationLookup = designationLookup;
        this.companyLookup = companyLookup;
        this.minimumWageRateLookup = minimumWageRateLookup;
        this.payrollRateLookup = payrollRateLookup;
        this.payrollSettingLookup = payrollSettingLookup;
        this.designationStatutoryLookup = designationStatutoryLookup;
        this.payComponentLookup = payComponentLookup;
        this.workerLookup = workerLookup;
        this.clock = clock;
        this.creditDeductions = creditDeductions;
        this.deductionBreakdown = deductionBreakdown;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LocalDate> latestCreditDate(UUID vacancyApplicationId) {
        return payrollCredits.findLatestCreditDate(vacancyApplicationId);
    }

    @Override
    @Transactional
    public void releaseHeldCredits(UUID vacancyApplicationId) {
        List<PayrollCredit> held = payrollCredits.findByVacancyApplicationIdAndStatus(vacancyApplicationId, PayrollCreditStatus.HELD);
        held.forEach(PayrollCredit::release);
        payrollCredits.saveAll(held);
    }

    @Override
    @Transactional
    public void forfeitHeldCredits(UUID vacancyApplicationId) {
        List<PayrollCredit> held = payrollCredits.findByVacancyApplicationIdAndStatus(vacancyApplicationId, PayrollCreditStatus.HELD);
        held.forEach(PayrollCredit::forfeit);
        payrollCredits.saveAll(held);
    }

    /** Admin read of one credit, plus its itemized deduction breakdown - {@code payroll.view_credits}, gated at the controller. */
    @Transactional(readOnly = true)
    public PayrollCreditDetailView get(UUID id) {
        PayrollCredit credit = payrollCredits.findById(id).orElseThrow(() -> new ResourceNotFoundException("Payroll credit not found"));
        PayrollCreditView view = toView(credit);
        return new PayrollCreditDetailView(view.id(), view.vacancyApplicationId(), view.workerId(), view.companyId(),
                view.attendanceId(), view.creditDate(), view.creditType(), view.grossEarning(), view.basic(), view.hra(),
                view.conveyance(), view.bonus(), view.el(), view.employeePf(), view.employeeEsic(), view.employerPfTotal(),
                view.employerEsic(), view.gratuity(), view.totalDeductionsApplied(), view.netAmount(), view.overtimeMinutes(),
                view.status(), view.payrollMonthCloseId(), view.createdAt(), deductionBreakdown.resolveForCredit(id));
    }

    /** The admin listing - paginated, filterable; this table grows without bound over time (one row per worked day per assignment). */
    @Transactional(readOnly = true)
    public PageResponse<PayrollCreditView> list(PayrollCreditSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<PayrollCredit>> predicates = new ArrayList<>();
        if (criteria.companyId() != null) {
            predicates.add(PayrollCreditSpecifications.hasCompanyId(criteria.companyId()));
        }
        if (criteria.workerId() != null) {
            predicates.add(PayrollCreditSpecifications.hasWorkerId(criteria.workerId()));
        }
        if (criteria.vacancyApplicationId() != null) {
            predicates.add(PayrollCreditSpecifications.hasVacancyApplicationId(criteria.vacancyApplicationId()));
        }
        if (criteria.creditTypes() != null && !criteria.creditTypes().isEmpty()) {
            predicates.add(PayrollCreditSpecifications.hasCreditTypes(criteria.creditTypes()));
        }
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(PayrollCreditSpecifications.hasStatuses(criteria.statuses()));
        }
        if (criteria.creditDateFrom() != null && criteria.creditDateTo() != null) {
            predicates.add(PayrollCreditSpecifications.creditDateBetween(criteria.creditDateFrom(), criteria.creditDateTo()));
        }
        Page<PayrollCredit> page = payrollCredits.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PayrollCreditService::toView));
    }

    private static PayrollCreditView toView(PayrollCredit c) {
        return new PayrollCreditView(c.getId(), c.getVacancyApplicationId(), c.getWorkerId(), c.getCompanyId(), c.getAttendanceId(),
                c.getCreditDate(), c.getCreditType(), c.getGrossEarning(), c.getBasic(), c.getHra(), c.getConveyance(), c.getBonus(),
                c.getEl(), c.getEmployeePf(), c.getEmployeeEsic(), c.getEmployerPfTotal(), c.getEmployerEsic(), c.getGratuity(),
                c.getTotalDeductionsApplied(), c.getNetAmount(), c.getOvertimeMinutes(), c.getStatus(), c.getPayrollMonthCloseId(),
                c.getCreatedAt());
    }

    @Override
    @Transactional
    public void ingestWorkingDay(PayrollIngestionRequest request) {
        DesignationSummary designation = designationLookup.get(request.designationId());
        CreditType creditType = resolveCreditType(request);

        ComponentSplit split = null;
        BigDecimal grossEarning = null;
        if (!payrollCredits.existsByVacancyApplicationIdAndCreditDateAndCreditType(
                request.vacancyApplicationId(), request.creditDate(), creditType)) {
            Computed computed = computeAndSaveDayCredit(request, designation, creditType);
            split = computed.split();
            grossEarning = computed.grossEarning();
        }

        if (request.overtimeMinutes() != null && request.overtimeMinutes() > 0 && request.overtimeAllowed()
                && !payrollCredits.existsByVacancyApplicationIdAndCreditDateAndCreditType(
                        request.vacancyApplicationId(), request.creditDate(), CreditType.OVERTIME)) {
            // Needs THIS SAME day's own Basic/HRA/Conveyance (Sec 2.5's "that credit-period's own computed
            // Basic figure") - recompute if the day credit above already existed from an earlier call
            // (cheap, pure-function-backed, deterministic given the same inputs).
            if (split == null) {
                split = recomputeSplitOnly(request, designation, creditType);
            }
            createOvertimeCredit(request, split);
        }
    }

    private record Computed(ComponentSplit split, BigDecimal grossEarning) {
    }

    private Computed computeAndSaveDayCredit(PayrollIngestionRequest request, DesignationSummary designation, CreditType creditType) {
        RequestVacancyType vacancyType = RequestVacancyType.valueOf(request.vacancyType());
        LocalDate creditDate = request.creditDate();
        YearMonth yearMonth = YearMonth.from(creditDate);
        int daysInMonth = yearMonth.lengthOfMonth();
        BigDecimal normalWorkingDayHours = payrollSettingLookup.getNumber(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, creditDate);
        MinimumWageRateSummary minimumWage = resolveMinimumWage(request, designation, creditDate);
        BigDecimal bonusBaseCeilingConstant = payrollSettingLookup.getNumber(PayrollSettingKey.BONUS_BASE_CEILING, creditDate);

        ComponentSplit split;
        BigDecimal grossEarning;
        if (vacancyType == RequestVacancyType.SALARY) {
            BigDecimal monthlyCeiling = PayrollSplitCalculator.monthlyBonusBaseCeiling(
                    bonusBaseCeilingConstant, minimumWage.minDailyRate(), daysInMonth);
            ComponentSplit monthly = PayrollSplitCalculator.splitSalaryMonthly(request.payRate(), minimumWage.minDailyRate(),
                    daysInMonth, request.bonusPercent(), request.elAmount(), monthlyCeiling);
            split = PayrollSplitCalculator.perDayShare(monthly, daysInMonth);
            grossEarning = split.totalRemuneration();
        } else {
            BigDecimal bonusPercent = payrollSettingLookup.getNumber(PayrollSettingKey.DEFAULT_BONUS_PERCENT, creditDate);
            BigDecimal elPercent = payrollSettingLookup.getNumber(PayrollSettingKey.DEFAULT_EL_PERCENT, creditDate);
            BigDecimal dailyCeiling = PayrollSplitCalculator.dailyBonusBaseCeiling(
                    bonusBaseCeilingConstant, minimumWage.minDailyRate(), daysInMonth);
            long regularMinutes = regularWorkedMinutes(request, vacancyType);
            BigDecimal minimumWageFloor = resolveNonSalaryMinimumWageFloor(vacancyType, minimumWage, normalWorkingDayHours, regularMinutes);
            if (vacancyType == RequestVacancyType.PIECE_RATE) {
                // Sec 2.2's "low-earning day" formula - topped up to the minimum-wage floor BEFORE the
                // split (never a plain carve-out of Basic alone, unlike DAILY/HOURLY) - see this class's
                // own Javadoc and PayrollSplitCalculator.splitLowEarning's.
                grossEarning = resolveNonSalaryGrossEarning(request, vacancyType, regularMinutes).max(minimumWageFloor);
                split = PayrollSplitCalculator.splitLowEarning(grossEarning, bonusPercent, elPercent);
            } else {
                grossEarning = resolveNonSalaryGrossEarning(request, vacancyType, regularMinutes);
                split = PayrollSplitCalculator.splitCarveOut(grossEarning, minimumWageFloor, bonusPercent, elPercent, dailyCeiling);
            }
        }

        Set<String> wageBaseExcludedCodes = payComponentLookup.wageBaseExcludedComponentCodes(creditDate);
        BigDecimal statutoryBase = PayrollSplitCalculator.statutoryBase(split, wageBaseExcludedCodes);
        CostPercentages percentages = resolveCostPercentages(designation, creditDate);

        BigDecimal employeePfNormal = percentOf(statutoryBase, percentages.employeePf());
        BigDecimal employeePf = capEmployeePf(request.workerId(), creditDate, yearMonth, employeePfNormal);
        BigDecimal employeeEsic = percentOf(statutoryBase, percentages.employeeEsic());
        BigDecimal employerPfTotal = percentOf(statutoryBase, percentages.employerPfTotal());
        BigDecimal employerEsic = percentOf(statutoryBase, percentages.employerEsic());
        BigDecimal gratuity = percentOf(statutoryBase, percentages.gratuity());

        BigDecimal minimumWageFloorForWall = vacancyType == RequestVacancyType.SALARY ? minimumWage.minDailyRate()
                : resolveNonSalaryMinimumWageFloor(vacancyType, minimumWage, normalWorkingDayHours, regularWorkedMinutes(request, vacancyType));
        List<DeductionAmount> deductions = deductionLookup.activeDeductionsFor(request.workerId(), request.companyId(), creditDate);
        BigDecimal requestedDeductions = deductions.stream().map(DeductionAmount::amount).reduce(ZERO, BigDecimal::add);
        DeductionWalls walls = deductions.isEmpty() ? null : deductionWalls(creditDate);
        BigDecimal appliedDeduction = ZERO;
        if (walls != null) {
            // Sec 9.1 step 3's two walls, both now Payroll Settings (step 1c): the deductions may never take
            // more than MAX_TOTAL_DEDUCTION_PERCENT of the wages, nor (while MIN_WAGE_WALL is On) bring the day
            // below the minimum wage. Read only when there is something to deduct.
            BigDecimal maxByPercentWall = percentOf(grossEarning, walls.maxPercent());
            BigDecimal maxAllowedDeduction = walls.minimumWageWallOn()
                    ? grossEarning.subtract(minimumWageFloorForWall).max(ZERO).min(maxByPercentWall)
                    : maxByPercentWall;
            appliedDeduction = requestedDeductions.min(maxAllowedDeduction.max(ZERO));
        }

        BigDecimal netAmount = grossEarning.subtract(appliedDeduction).subtract(employeePf).subtract(employeeEsic);

        PayrollCredit credit = new PayrollCredit(request.vacancyApplicationId(), request.workerId(), request.companyId(),
                request.attendanceId(), creditDate, creditType, grossEarning, split.basic(), split.hra(), split.conveyance(),
                split.bonus(), split.el(), employeePf, employeeEsic, employerPfTotal, employerEsic, gratuity,
                appliedDeduction, netAmount, null);
        if (shouldHold(request)) {
            credit.hold();
        }
        credit = payrollCredits.save(credit);
        saveDeductionBreakdown(credit.getId(), deductions, requestedDeductions, appliedDeduction);

        for (DeductionAmount deduction : deductions) {
            if (!deduction.recurring()) {
                // Consumed-in-full the moment it is counted into this credit's pool at all, even if the
                // AGGREGATE cap reduced what was actually applied - DeductionLookupService has no
                // partial-consumption concept (see DeductionAmount's own Javadoc on this addition).
                deductionLookup.markApplied(deduction.deductionId());
            }
        }

        if (requestedDeductions.compareTo(appliedDeduction) > 0) {
            raiseCreditAnomaly(request.workerId(), request.companyId(), credit.getId(), PayrollAnomalyType.DEDUCTION_CAPPED,
                    "Requested deductions of " + requestedDeductions + " capped to " + appliedDeduction
                            + " by the " + walls.text() + ".");
        }
        if (netAmount.signum() < 0) {
            raiseCreditAnomaly(request.workerId(), request.companyId(), credit.getId(), PayrollAnomalyType.NEGATIVE_NET,
                    "Net amount for this credit is negative: " + netAmount);
        }
        checkMissingStatutoryNumbers(request.workerId(), request.companyId());

        return new Computed(split, grossEarning);
    }

    /**
     * Persists the itemized {@link PayrollCreditDeduction} breakdown behind this credit's own {@code
     * appliedDeduction} total - the authoritative, point-in-time record of exactly which deduction(s)
     * contributed how much, read back later by {@link DeductionBreakdownResolver} (the single-credit admin
     * detail view, the earning calendar) instead of ever re-deriving "what's currently active" for a past
     * date (see {@code PayrollCreditDeduction}'s own Javadoc on why that re-derivation is unsafe).
     *
     * <p>When nothing was capped, each line is simply that deduction's own requested amount. When the
     * minimum-wage/50%-of-wages wall capped the aggregate, every line is scaled down proportionally to its
     * own share of {@code requested}, except the LAST line, which absorbs whatever rounding remainder is
     * left - the same "spread the remainder onto the last item" technique {@link
     * PayrollSplitCalculator#perDayShare} already uses - so the lines always sum to EXACTLY {@code applied},
     * never a paisa more or less, regardless of HALF_UP rounding on the others.</p>
     */
    private void saveDeductionBreakdown(UUID creditId, List<DeductionAmount> deductions, BigDecimal requested, BigDecimal applied) {
        if (deductions.isEmpty() || applied.signum() == 0) {
            return;
        }
        boolean capped = requested.compareTo(applied) > 0;
        BigDecimal remaining = applied;
        for (int i = 0; i < deductions.size(); i++) {
            DeductionAmount deduction = deductions.get(i);
            BigDecimal lineAmount;
            if (!capped) {
                lineAmount = deduction.amount();
            } else if (i == deductions.size() - 1) {
                lineAmount = remaining;
            } else {
                lineAmount = deduction.amount().multiply(applied).divide(requested, PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP);
                remaining = remaining.subtract(lineAmount);
            }
            if (lineAmount.signum() > 0) {
                creditDeductions.save(new PayrollCreditDeduction(creditId, deduction.deductionId(), lineAmount));
            }
        }
    }

    /** Re-derives JUST the component split (no save, no side effects) for a day whose credit already exists from an earlier call but whose OVERTIME sibling does not yet. Pure re-computation is safe/cheap: every input is either a rate effective AS OF {@code creditDate} or this same immutable request, so it reproduces the exact same split deterministically. */
    private ComponentSplit recomputeSplitOnly(PayrollIngestionRequest request, DesignationSummary designation, CreditType creditType) {
        RequestVacancyType vacancyType = RequestVacancyType.valueOf(request.vacancyType());
        LocalDate creditDate = request.creditDate();
        YearMonth yearMonth = YearMonth.from(creditDate);
        int daysInMonth = yearMonth.lengthOfMonth();
        MinimumWageRateSummary minimumWage = resolveMinimumWage(request, designation, creditDate);
        BigDecimal bonusBaseCeilingConstant = payrollSettingLookup.getNumber(PayrollSettingKey.BONUS_BASE_CEILING, creditDate);
        if (vacancyType == RequestVacancyType.SALARY) {
            BigDecimal monthlyCeiling = PayrollSplitCalculator.monthlyBonusBaseCeiling(
                    bonusBaseCeilingConstant, minimumWage.minDailyRate(), daysInMonth);
            ComponentSplit monthly = PayrollSplitCalculator.splitSalaryMonthly(request.payRate(), minimumWage.minDailyRate(),
                    daysInMonth, request.bonusPercent(), request.elAmount(), monthlyCeiling);
            return PayrollSplitCalculator.perDayShare(monthly, daysInMonth);
        }
        BigDecimal normalWorkingDayHours = payrollSettingLookup.getNumber(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, creditDate);
        BigDecimal bonusPercent = payrollSettingLookup.getNumber(PayrollSettingKey.DEFAULT_BONUS_PERCENT, creditDate);
        BigDecimal elPercent = payrollSettingLookup.getNumber(PayrollSettingKey.DEFAULT_EL_PERCENT, creditDate);
        BigDecimal dailyCeiling = PayrollSplitCalculator.dailyBonusBaseCeiling(
                bonusBaseCeilingConstant, minimumWage.minDailyRate(), daysInMonth);
        long regularMinutes = regularWorkedMinutes(request, vacancyType);
        BigDecimal minimumWageFloor = resolveNonSalaryMinimumWageFloor(vacancyType, minimumWage, normalWorkingDayHours, regularMinutes);
        if (vacancyType == RequestVacancyType.PIECE_RATE) {
            BigDecimal grossEarning = resolveNonSalaryGrossEarning(request, vacancyType, regularMinutes).max(minimumWageFloor);
            return PayrollSplitCalculator.splitLowEarning(grossEarning, bonusPercent, elPercent);
        }
        BigDecimal grossEarning = resolveNonSalaryGrossEarning(request, vacancyType, regularMinutes);
        return PayrollSplitCalculator.splitCarveOut(grossEarning, minimumWageFloor, bonusPercent, elPercent, dailyCeiling);
    }

    /**
     * Sec 2.5 - a SEPARATE lump-sum credit, no component split, no statutory step at all (explicit,
     * confirmed exclusion, never a judgment call). {@code base per hour} is this SAME day's own basic
     * (BASIC) or basic+HRA+conveyance (GROSS), converted to an hourly figure by dividing by this
     * assignment's own scheduled shift length - the spec names the rupee figure each wageBase resolves to
     * but not this hourly-conversion step explicitly, so it is flagged here as this class's own
     * interpretation of "base per hour", not a literal quote.
     */
    private void createOvertimeCredit(PayrollIngestionRequest request, ComponentSplit daySplit) {
        long shiftMinutes = shiftDurationMinutes(request.shiftStartTime(), request.shiftEndTime());
        BigDecimal baseRupeeAmount = "GROSS".equals(request.overtimeBase())
                ? daySplit.basic().add(daySplit.hra()).add(daySplit.conveyance())
                : daySplit.basic();
        BigDecimal hourlyBase = baseRupeeAmount.divide(
                BigDecimal.valueOf(shiftMinutes).divide(SIXTY, PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP),
                PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP);
        BigDecimal overtimeHours = BigDecimal.valueOf(request.overtimeMinutes()).divide(SIXTY, PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP);
        BigDecimal overtimeGross = hourlyBase.multiply(request.overtimeRateMultiplier()).multiply(overtimeHours)
                .setScale(PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP);

        PayrollCredit credit = new PayrollCredit(request.vacancyApplicationId(), request.workerId(), request.companyId(),
                request.attendanceId(), request.creditDate(), CreditType.OVERTIME, overtimeGross, null, null, null, null, null,
                null, null, null, null, null, ZERO, overtimeGross, request.overtimeMinutes());
        if (shouldHold(request)) {
            credit.hold();
        }
        payrollCredits.save(credit);
    }

    /**
     * Whether a just-computed credit should be saved {@link PayrollCreditStatus#HELD} rather than
     * immediately {@code OPEN} - true only for an unpaid trial window whose pass/fail outcome is not yet
     * known (see {@link PayrollCreditStatus#HELD}'s own Javadoc). Applied uniformly to every credit type a
     * day can produce (DAY/WEEK_OFF_WORK/TRIAL/OVERTIME) - Sec 5.5's rule is about the worker's pay for the
     * day as a whole, not about any one credit type specifically. Keys off {@code request.trialPassed()}
     * (the REAL, worked-time-based fact), never {@link #isWithinTrialWindow}'s calendar-based label - a day
     * can fall outside that approximate label while the trial has still genuinely not resolved yet (e.g.
     * absences delaying worked-time accumulation), and such a day must still be held.
     */
    private static boolean shouldHold(PayrollIngestionRequest request) {
        return !request.trialPeriodPaid() && !request.trialPassed();
    }

    // ================================================================================================
    // Resolution helpers
    // ================================================================================================

    private MinimumWageRateSummary resolveMinimumWage(PayrollIngestionRequest request, DesignationSummary designation, LocalDate asOf) {
        if (designation.skillCategoryId() == null) {
            throw new BusinessRuleException("Designation " + designation.id() + " has no skill category assigned - cannot resolve minimum wage.");
        }
        UUID stateId = companyLookup.addressStateIdIfBelongsToCompany(request.companyId(), request.companyAddressId())
                .orElseThrow(() -> new BusinessRuleException(
                        "Cannot resolve the state for vacancy application " + request.vacancyApplicationId() + "'s company address."));
        return minimumWageRateLookup.resolve(stateId, designation.skillCategoryId(), asOf)
                .orElseThrow(() -> new BusinessRuleException(
                        "No minimum wage rate configured for this assignment's state and skill category as of " + asOf + "."));
    }

    private BigDecimal resolveNonSalaryGrossEarning(PayrollIngestionRequest request, RequestVacancyType vacancyType, long regularMinutes) {
        return switch (vacancyType) {
            case DAILY -> request.payRate().setScale(PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP);
            case HOURLY -> request.payRate().multiply(BigDecimal.valueOf(regularMinutes))
                    .divide(SIXTY, PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP);
            case PIECE_RATE -> resolvePieceRateGrossEarning(request);
            case SALARY -> throw new IllegalStateException("Not applicable to " + vacancyType);
        };
    }

    /** {@code unitsCompleted * payRate} - the sweep never calls {@link #ingestWorkingDay} for a PIECE_RATE day until an approved units figure exists (see {@code PayrollCreditSweepService}'s own gate), so a null here is an invariant violation by the caller, not a normal "not yet recorded" state. */
    private static BigDecimal resolvePieceRateGrossEarning(PayrollIngestionRequest request) {
        if (request.unitsCompleted() == null) {
            throw new BusinessRuleException(
                    "No approved units-completed figure on file for this PIECE_RATE day - cannot compute its earning.");
        }
        return request.unitsCompleted().multiply(request.payRate()).setScale(PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP);
    }

    /** "Minimum wage pro-rated to shift hours" (Sec 2.1) - DAILY uses the full daily floor; HOURLY/PIECE_RATE scale the hourly-equivalent floor by the SAME regular minutes this credit actually covers. */
    private BigDecimal resolveNonSalaryMinimumWageFloor(RequestVacancyType vacancyType, MinimumWageRateSummary minimumWage,
                                                        BigDecimal normalWorkingDayHours, long regularMinutes) {
        return switch (vacancyType) {
            case DAILY -> minimumWage.minDailyRate();
            case HOURLY, PIECE_RATE -> minimumWage.minDailyRate()
                    .divide(normalWorkingDayHours, PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(regularMinutes)).divide(SIXTY, PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP);
            case SALARY -> throw new IllegalStateException("Not applicable to " + vacancyType);
        };
    }

    /**
     * {@code ON_LEAVE_PAID}: the full scheduled shift, no measured time exists (see {@link
     * PayrollIngestionRequest#onLeavePaid}'s own Javadoc). Otherwise min(actual worked minutes, scheduled
     * shift minutes) - reproduces every one of {@code AttendanceService.computeCheckOut}'s four worked-
     * example outcomes exactly without this module ever calling that one's internals: leaving early pays
     * actual time; within/beyond grace without qualifying overtime both pay to scheduled end only; beyond
     * grace WITH overtime pays to scheduled end here PLUS the stored {@code overtimeMinutes} as a separate
     * credit.
     */
    private long regularWorkedMinutes(PayrollIngestionRequest request, RequestVacancyType vacancyType) {
        if (vacancyType != RequestVacancyType.HOURLY && vacancyType != RequestVacancyType.PIECE_RATE) {
            return 0; // not applicable to any other type - resolveNonSalaryGrossEarning never reads this for them.
        }
        long scheduled = shiftDurationMinutes(request.shiftStartTime(), request.shiftEndTime());
        if (request.onLeavePaid()) {
            return scheduled;
        }
        long actual = Math.max(0, Duration.between(request.checkInAt(), request.checkOutAt()).toMinutes());
        return Math.min(actual, scheduled);
    }

    private static long shiftDurationMinutes(LocalTime shiftStart, LocalTime shiftEnd) {
        long startMinute = shiftStart.toSecondOfDay() / 60L;
        long endMinute = shiftEnd.toSecondOfDay() / 60L;
        long duration = endMinute - startMinute;
        return duration > 0 ? duration : duration + 24 * 60L; // crosses midnight
    }

    /**
     * LABEL ONLY (see class Javadoc) - approximates "still within the configured trial window" from
     * calendar-time elapsed since assignment start, converting an hours-based trial (non-SALARY) to an
     * equivalent whole-day count via this assignment's own scheduled shift length (rounded UP, so a
     * partial day's worth of trial hours still counts the WHOLE day it falls on as within-trial). Week-off
     * work takes precedence in {@link #resolveCreditType} (a more specific, operationally important label).
     */
    private boolean isWithinTrialWindow(PayrollIngestionRequest request, RequestVacancyType vacancyType) {
        Integer trialDayCountEquivalent = resolveTrialDayCountEquivalent(request, vacancyType);
        if (trialDayCountEquivalent == null) {
            return false;
        }
        LocalDate assignmentStartDate = request.assignmentStartedAt().atZone(clock.getZone()).toLocalDate();
        LocalDate trialWindowEnd = assignmentStartDate.plusDays(trialDayCountEquivalent - 1L);
        return !request.creditDate().isAfter(trialWindowEnd);
    }

    private Integer resolveTrialDayCountEquivalent(PayrollIngestionRequest request, RequestVacancyType vacancyType) {
        if (vacancyType == RequestVacancyType.SALARY) {
            return request.trialPeriodDays();
        }
        if (request.trialPeriodHours() == null) {
            return null;
        }
        long shiftMinutes = shiftDurationMinutes(request.shiftStartTime(), request.shiftEndTime());
        long thresholdMinutes = request.trialPeriodHours() * 60L;
        return (int) Math.ceil(thresholdMinutes / (double) shiftMinutes);
    }

    private CreditType resolveCreditType(PayrollIngestionRequest request) {
        if (request.weekOffDays().contains(request.creditDate().getDayOfWeek())) {
            return CreditType.WEEK_OFF_WORK;
        }
        RequestVacancyType vacancyType = RequestVacancyType.valueOf(request.vacancyType());
        if (isWithinTrialWindow(request, vacancyType)) {
            return CreditType.TRIAL;
        }
        return CreditType.DAY;
    }

    /**
     * Employee and employer PF/ESIC/gratuity percentages, each zero (and never resolved at all) when the designation's
     * statutory switch for that category is Off on the credit date (V72: dated switches, "no row = On") - mirrors
     * {@code VacancyService.resolveCostPercentages}'s identical reasoning (a separate, small copy - that method is
     * private to a different module's class, not reachable from here).
     */
    private CostPercentages resolveCostPercentages(DesignationSummary designation, LocalDate asOf) {
        DesignationStatutorySwitches switches = designationStatutoryLookup.switchesOn(designation.id(), asOf);
        BigDecimal employeePf = switches.epfOn() ? payrollRateLookup.getRateValue(LegacyStatutoryRate.EMPLOYEE_PF_PERCENT, asOf) : ZERO;
        BigDecimal employeeEsic = switches.esicOn() ? payrollRateLookup.getRateValue(LegacyStatutoryRate.EMPLOYEE_ESIC_PERCENT, asOf) : ZERO;
        BigDecimal employerPfTotal = switches.epfOn() ? resolveEmployerPfPercent(asOf) : ZERO;
        BigDecimal employerEsic = switches.esicOn() ? payrollRateLookup.getRateValue(LegacyStatutoryRate.EMPLOYER_ESIC_PERCENT, asOf) : ZERO;
        BigDecimal gratuity = switches.gratuityOn() ? payrollRateLookup.getRateValue(LegacyStatutoryRate.GRATUITY_PERCENT, asOf) : ZERO;
        return new CostPercentages(employeePf, employeeEsic, employerPfTotal, employerEsic, gratuity);
    }

    private BigDecimal resolveEmployerPfPercent(LocalDate asOf) {
        return payrollRateLookup.getRateValue(LegacyStatutoryRate.EMPLOYER_EPF_PERCENT, asOf)
                .add(payrollRateLookup.getRateValue(LegacyStatutoryRate.EMPLOYER_EPS_PERCENT, asOf))
                .add(payrollRateLookup.getRateValue(LegacyStatutoryRate.EMPLOYER_EDLI_PERCENT, asOf))
                .add(payrollRateLookup.getRateValue(LegacyStatutoryRate.EMPLOYER_PF_ADMIN_PERCENT, asOf));
    }

    /** The two deduction walls in force on a credit's date (Payroll Settings, step 1c). */
    private record DeductionWalls(BigDecimal maxPercent, boolean minimumWageWallOn) {

        /** {@code minimum-wage/50%-of-wages wall}, or {@code 50%-of-wages wall} while the minimum-wage wall is Off. */
        String text() {
            String percent = maxPercent.stripTrailingZeros().toPlainString() + "%-of-wages wall";
            return minimumWageWallOn ? "minimum-wage/" + percent : percent;
        }
    }

    private DeductionWalls deductionWalls(LocalDate creditDate) {
        return new DeductionWalls(payrollSettingLookup.getNumber(PayrollSettingKey.MAX_TOTAL_DEDUCTION_PERCENT, creditDate),
                "ON".equals(payrollSettingLookup.getChoice(PayrollSettingKey.MIN_WAGE_WALL, creditDate)));
    }

    private record CostPercentages(BigDecimal employeePf, BigDecimal employeeEsic, BigDecimal employerPfTotal,
                                   BigDecimal employerEsic, BigDecimal gratuity) {
    }

    /**
     * The Sec 3.2/3.3 running monthly cap - see class Javadoc. Skips the aggregate query entirely when the
     * normal amount is already zero (a disabled designation, the overwhelmingly common reason), a cheap,
     * correctness-preserving short-circuit.
     *
     * <p><strong>Concurrency.</strong> Acquires a Postgres advisory lock on (worker, month) BEFORE reading
     * {@link PayrollCreditRepository#sumEmployeePf} and holds it until this transaction commits (see
     * {@link PayrollCreditRepository#acquireEmployeePfCapLock}'s own Javadoc) - without it, two concurrent
     * credits for the same worker/month could both read the same already-applied total and both under-cap
     * against it, letting the combined total exceed the legal cap.</p>
     */
    private BigDecimal capEmployeePf(UUID workerId, LocalDate creditDate, YearMonth yearMonth, BigDecimal normalAmount) {
        if (normalAmount.signum() == 0) {
            return ZERO;
        }
        payrollCredits.acquireEmployeePfCapLock(pfCapLockKey(workerId, yearMonth));
        BigDecimal pfWageCeiling = payrollRateLookup.getRateValue(LegacyStatutoryRate.PF_WAGE_CEILING, creditDate);
        BigDecimal employeePfPercent = payrollRateLookup.getRateValue(LegacyStatutoryRate.EMPLOYEE_PF_PERCENT, creditDate);
        BigDecimal monthlyCap = percentOf(pfWageCeiling, employeePfPercent);
        BigDecimal alreadyAppliedThisMonth = payrollCredits.sumEmployeePf(workerId, yearMonth.atDay(1), yearMonth.atEndOfMonth());
        BigDecimal headroom = monthlyCap.subtract(alreadyAppliedThisMonth).max(ZERO);
        return normalAmount.min(headroom);
    }

    /**
     * Combines the worker's UUID with the calendar month into one lock key for {@link
     * PayrollCreditRepository#acquireEmployeePfCapLock} - a collision between two different (worker, month)
     * pairs only costs a harmless extra wait (the cap check still re-reads {@link
     * PayrollCreditRepository#sumEmployeePf} under the lock), never a correctness problem.
     */
    private static long pfCapLockKey(UUID workerId, YearMonth yearMonth) {
        long monthOrdinal = yearMonth.getYear() * 12L + yearMonth.getMonthValue();
        return workerId.getMostSignificantBits() ^ workerId.getLeastSignificantBits() ^ monthOrdinal;
    }

    private void checkMissingStatutoryNumbers(UUID workerId, UUID companyId) {
        Optional<WorkerStatutorySummary> detail = workerLookup.statutoryDetail(workerId);
        boolean hasUan = detail.map(d -> d.uanNumber() != null).orElse(false);
        boolean hasEsic = detail.map(d -> d.esicNumber() != null).orElse(false);
        if (!hasUan) {
            raiseWorkerAnomalyIfNotAlreadyOpen(workerId, companyId, PayrollAnomalyType.MISSING_UAN, "No UAN number on file for this worker.");
        }
        if (!hasEsic) {
            raiseWorkerAnomalyIfNotAlreadyOpen(workerId, companyId, PayrollAnomalyType.MISSING_ESIC, "No ESIC number on file for this worker.");
        }
    }

    private void raiseWorkerAnomalyIfNotAlreadyOpen(UUID workerId, UUID companyId, PayrollAnomalyType type, String details) {
        if (anomalies.existsByWorkerIdAndAnomalyTypeAndResolvedFalse(workerId, type)) {
            return; // already on the worklist and unresolved - never re-flag the same worker-level fact daily.
        }
        anomalies.save(new PayrollAnomaly(workerId, companyId, null, type, clock.instant(), details));
    }

    private void raiseCreditAnomaly(UUID workerId, UUID companyId, UUID payrollCreditId, PayrollAnomalyType type, String details) {
        anomalies.save(new PayrollAnomaly(workerId, companyId, payrollCreditId, type, clock.instant(), details));
    }

    private static BigDecimal percentOf(BigDecimal base, BigDecimal percent) {
        return base.multiply(percent).divide(BigDecimal.valueOf(100), PayrollSplitCalculator.SCALE, RoundingMode.HALF_UP);
    }
}
