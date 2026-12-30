package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentResult;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryMonthFactsSource;
import in.anytimework.atwbackend.payroll.credit.application.CreditRulesLoader.CreditRules;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.CreditedDay;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.CompanyMonth;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitRelease;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitReleaseRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotal;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.payroll.domain.ReadCommittedGuard;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.festival.application.FestivalPayLimits;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Real payroll credits on the new engine (plan §5, §16 step 1f): attendance hands over one day at a time (a day that
 * became final, or the payroll sweep's walk) and this works out and saves that day's credits.
 *
 * <p><b>Which credits a day gets</b> (plan §18 AI-1 to AI-3): a Daily, Hourly or Piece Rate worked day gets a
 * {@link CreditType#DAY} credit; every employed day of a Salary month gets a {@link CreditType#SALARY_DAY} credit (a
 * worked day with its shift, a week-off with none), so a full month pays exactly the salary. A worked week-off adds a
 * {@link CreditType#WEEK_OFF_WORK} credit and approved overtime an {@link CreditType#OVERTIME} credit (Example 13); an
 * Extra Pay credit that comes to ₹0 is not saved.</p>
 *
 * <p><b>What a credit saves</b>: one earning line per engine line, one statutory line per statutory row (with the rate
 * row it used), the deductions taken, and the versions and settings used (AI-20). Every total on the credit is the sum
 * of its own lines, so the lines always explain the credit; net = gross − worker statutory − the part sent to funds −
 * deductions (AI-10).</p>
 *
 * <p><b>Payroll month</b> (plan §18 AJ-17, AL-9): every credit keeps its work date, which decides the rates, settings
 * and terms, and counts in a payroll month picked by {@link PayrollMonths} when it is written: the work month, or the
 * first later month that isn't fully closed. The running totals (the PF wage ceiling) are the payroll month's.</p>
 *
 * <p><b>Money state</b> (plan §18 AJ-19 to AJ-21, AR-1 to AR-3): every credit keeps the vacancy type it was paid under
 * and starts by ONE rule, worked out under the locks the writer already holds: an unpaid trial's credit is HELD; a
 * Daily, Hourly or Piece Rate credit is RELEASED at once (AT_ONCE); a Salary credit is RELEASED when its payroll month
 * is already released (MONTH_RELEASE, which wins) or when the assignment's exit marker covers its day (EXIT), and
 * otherwise PENDING until its month's release or the worker's exit ({@link #releaseAtExit}). A release from HELD
 * applies the same rule. So a PENDING credit only ever sits in a month that hasn't been released.</p>
 *
 * <p><b>Trial</b>: a credit of an unpaid trial that hasn't passed is saved HELD in a provisional payroll month. It is
 * worked out against that month's running totals plus the same trial's earlier held days of that month, but doesn't
 * add to the totals; release moves it into the first month from there on that isn't fully closed and adds it there,
 * as saved (AI-14). Forfeit ends it. A payable credit of an assignment whose unpaid trial still has HELD credits in
 * its payroll month (the trial was passed a moment ago; their release follows) is worked out against them too, so
 * that release still fits under the ceiling (plan §18 AP-2).</p>
 *
 * <p><b>Corrections</b> (plan §18 AS, step 2a): this class only ever writes a day's missing credits and never works a
 * saved credit out again. When a credited day's facts change later, {@link PayrollCorrectionServiceImpl} posts the
 * difference as new {@link CreditType#CORRECTION} credits that reference the originals. An absence
 * ({@link DayKind#ABSENT}, which only a correction sends) plans no credit, so {@link #ingestDay} makes nothing for it.
 * A HELD correction waits with the unpaid trial like any HELD credit: a release moves it with the rest, and as its
 * lines may be negative the running totals take the released lines signed, netted per row and never below zero
 * ({@link RunningTotals.Month#applySigned}); a forfeit ends it too.</p>
 *
 * <p><b>Month-end adjustment</b> (step 2b, plan §18 AU): in Fixed Month days mode a Salary month gets
 * {@link CreditType#MONTH_END_ADJUSTMENT} credits, worked out and saved by {@link MonthEndAdjuster}
 * ({@link #postMonthEndAdjustment}). They are month lines, never days: the day reads here ({@link #hasCreditOn},
 * {@link #creditedDates}, the credit types a day already has) leave them out, so a day is credited as before. The money
 * paths need no change: a HELD one is released or forfeited with the trial's other HELD credits, and an exit release
 * releases a PENDING one like any Salary credit.</p>
 *
 * <p><b>Month net</b> (plan §18 AS-62): a day's new credits and a trial's release end with {@link MonthNetCheck}, which
 * raises or resolves the worker's MONTH_NET_NEGATIVE for each payroll month they changed, in the same transaction and
 * without a lock of its own. A release that can't take part of its lines off a month's running totals also raises
 * RELEASE_SHORTFALL (AS-63).</p>
 *
 * <p><b>Concurrency</b>: the ONE global lock order (plan §18 AP-6; attendance's {@code CreditedDayLock} holds the
 * same text): the assignment's day lock (attendance) -> the attendance row (FOR UPDATE) -> its attendance_approval
 * rows -> payroll's assignment advisory lock -> the assignment's exit marker ({@code payroll_exit_release}, read or
 * written only under that lock) -> the payroll month shared lock(s), ascending -> the worker's statutory eligibility
 * rows -> the worker's running-total rows for the payroll month -> the worker's deduction lock. Release and forfeit of
 * HELD credits: the assignment lock -> the marker -> the month locks -> the running totals. A correction
 * ({@link PayrollCorrectionServiceImpl#correctDay}): the assignment lock -> the marker -> the month shared lock(s) of
 * the months it is paid in, ascending -> the running totals of those months, ascending. A month-end adjustment
 * ({@link MonthEndAdjuster}): the assignment lock -> (attendance's facts, read without locks) -> the marker -> the
 * month shared lock(s) of the month it is paid in. An exit release: the assignment lock -> the marker -> the month
 * shared locks, ascending -> one bulk UPDATE. A month's release or full
 * close: its month's exclusive lock -> its payroll_month_close row -> (a release) one bulk UPDATE of that month's
 * PENDING credits. A path may skip a lock, never take one out of order, and never takes the day lock while holding a
 * row lock or a payroll lock; so two writers never wait for each other in a circle. Payroll itself never locks
 * attendance. The assignment lock means a check-out, an approval and a retry can't both credit a day, and that a credit
 * and an exit release of the same assignment can't miss each other (the credit reads the marker the release wrote, or
 * the release finds the PENDING credit the writer committed); the month lock that a credit and its month's release
 * can't either; the deduction lock that a recurring deduction is charged once a date even when two assignments are
 * credited at once (one-time deductions are also claimed atomically). Each day is its own transaction, so a failing day
 * keeps the days before it.</p>
 */
@Service
public class PayrollCreditService implements PayrollCreditIngestionService {

    private static final Logger log = LoggerFactory.getLogger(PayrollCreditService.class);

    private static final String EPF = "EPF";
    private static final String ESIC = "ESIC";
    /** The audit name of a change no person made (the convention of {@code shared.persistence.SecurityAuditorAware}). */
    private static final String SYSTEM_AUDITOR = "system";
    /** Keeps a worker's lock key apart from an assignment's (both are folded UUIDs). */
    private static final long WORKER_LOCK_SALT = 0x5741474553L;
    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    private final PayrollCreditRepository credits;
    private final PayrollCreditEarningRepository earnings;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final CreditRulesLoader rulesLoader;
    private final RunningTotals runningTotals;
    private final PayrollMonths payrollMonths;
    private final PayrollExitReleaseRepository exitReleases;
    private final CreditDeductions deductions;
    private final PayrollAnomalyRepository anomalies;
    private final MonthNetCheck monthNetCheck;
    private final StatutoryRateReader statutoryRates;
    private final MonthEndAdjuster monthEndAdjuster;
    private final ReleasedPayWatch releasedPay;
    private final Clock clock;

    PayrollCreditService(PayrollCreditRepository credits, PayrollCreditEarningRepository earnings,
                         PayrollCreditStatutoryRepository statutoryLines, CreditRulesLoader rulesLoader,
                         RunningTotals runningTotals, PayrollMonths payrollMonths,
                         PayrollExitReleaseRepository exitReleases, CreditDeductions deductions,
                         PayrollAnomalyRepository anomalies, MonthNetCheck monthNetCheck,
                         StatutoryRateReader statutoryRates, MonthEndAdjuster monthEndAdjuster,
                         ReleasedPayWatch releasedPay, Clock clock) {
        this.credits = credits;
        this.earnings = earnings;
        this.statutoryLines = statutoryLines;
        this.rulesLoader = rulesLoader;
        this.runningTotals = runningTotals;
        this.payrollMonths = payrollMonths;
        this.exitReleases = exitReleases;
        this.deductions = deductions;
        this.anomalies = anomalies;
        this.monthNetCheck = monthNetCheck;
        this.statutoryRates = statutoryRates;
        this.monthEndAdjuster = monthEndAdjuster;
        this.releasedPay = releasedPay;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasHeldCredits(UUID vacancyApplicationId) {
        return credits.existsByVacancyApplicationIdAndStatus(vacancyApplicationId, PayrollCreditStatus.HELD);
    }

    /**
     * Any credit on the date, of any type but the month-end adjustment (a month line that credits no day) and in any
     * status (the credited-day lock, plan §18 AJ-16).
     */
    /**
     * {@inheritDoc}
     *
     * <p>Both extras are worked out by the engine with the day's rules, against an empty month (the running totals only
     * move statutory lines, never the earnings compared); a festival outside the pay terms' Festival Pay limits pays
     * nothing (AY-3).</p>
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean weekOffWorkPaysMoreThanFestival(PayrollIngestionRequest request) {
        PayrollIngestionRequest.Day day = request.day();
        if (!day.weekOff() || !day.festival() || !day.weekOffWorkPayable() || !day.festivalWorkPayable()) {
            throw new IllegalArgumentException("Only a worked festival on a week-off, both extras payable, is compared");
        }
        try {
            CreditRules rules = rulesLoader.load(request);
            BigDecimal weekOff = calculated(CreditType.WEEK_OFF_WORK, rules, Map.of(), day.date()).totals().total();
            BigDecimal festival = rules.festival().outsideLimits() ? BigDecimal.ZERO
                    : calculated(CreditType.FESTIVAL_WORK, rules, Map.of(), day.date()).totals().total();
            return weekOff.compareTo(festival) > 0;
        } catch (RuntimeException e) {
            log.warn("Couldn't compare Week-off Work with Festival Work for assignment {} on {}, so its week-off"
                    + " decision is asked: {}", request.vacancyApplicationId(), day.date(), e.getMessage());
            return true;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasCreditOn(UUID vacancyApplicationId, LocalDate date) {
        return credits.existsByVacancyApplicationIdAndCreditDate(vacancyApplicationId, date);
    }

    /**
     * The credited dates of each assignment between two dates, in one query; none for no assignment. A month-end
     * adjustment credits no date.
     */
    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Set<LocalDate>> creditedDates(Collection<UUID> vacancyApplicationIds, LocalDate from,
                                                   LocalDate to) {
        if (vacancyApplicationIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Set<LocalDate>> dates = new HashMap<>();
        for (CreditedDay day : credits.findCreditedDays(vacancyApplicationIds, from, to)) {
            dates.computeIfAbsent(day.vacancyApplicationId(), k -> new HashSet<>()).add(day.creditDate());
        }
        return dates;
    }

    /**
     * Works out and saves the day's credits that don't exist yet: a credit the day already has is skipped and never
     * worked out again, so a repeat is safe, and a day sent again once its overtime or week-off work is decided gets
     * only that extra credit (spec §3.3). The credits count in the payroll month picked for the work date and start in
     * the money state of the start rule (see the class Javadoc); a day with nothing left to make takes no month lock
     * and reads no exit marker. Last, the worker's payroll month is checked for a net below zero (plan §18 AS-62,
     * {@link MonthNetCheck}), unless every credit saved is HELD.
     *
     * @return how many credits were saved
     * @throws BusinessRuleException    when a rule the day needs is missing, or the engine can't work the day out
     * @throws IllegalArgumentException for a request that can't happen (a paid day off of a non-Salary vacancy)
     * @throws IllegalStateException    when called inside a REPEATABLE READ or SERIALIZABLE transaction
     */
    @Override
    @Transactional
    public int ingestDay(PayrollIngestionRequest request) {
        List<CreditType> planned = plan(request);
        UUID assignmentId = request.vacancyApplicationId();
        LocalDate date = request.day().date();
        credits.lockAssignment(lockKey(assignmentId));
        Set<CreditType> existing = EnumSet.noneOf(CreditType.class);
        existing.addAll(credits.findCreditTypes(assignmentId, date));
        // A day pays one of Week-off Work and Festival Work, never both (plan §18 AY-8): once one is credited, the other
        // is never added.
        boolean extraDone = existing.contains(CreditType.WEEK_OFF_WORK) || existing.contains(CreditType.FESTIVAL_WORK);
        List<CreditType> todo = planned.stream()
                .filter(t -> !existing.contains(t))
                .filter(t -> !(extraDone && dayOffExtra(t)))
                .collect(Collectors.toCollection(ArrayList::new));
        if (todo.isEmpty()) {
            return 0;
        }

        // Whether the worker's exit already released this day (plan §18 AJ-21): only Salary pay waits for an exit. Read
        // under the assignment lock, the only lock the marker is ever written under, and before the month locks (the
        // lock order), so this credit and an exit release of the assignment can't miss each other.
        boolean exitReleased = request.vacancyType() == PayStructureType.SALARY
                && exitReleases.findByVacancyApplicationId(assignmentId).map(m -> m.coversDay(date)).orElse(false);

        // The month the day's credits are paid in (AJ-17): locked before the rules and the totals (the lock order).
        PayrollMonths.OpenMonth payrollMonth = payrollMonths.lockOpenMonth(request.companyId(), YearMonth.from(date));
        CreditRules rules = rulesLoader.load(request);
        // The festival's multiplier outside the limits of the day's pay terms (AY-3): no Festival Pay for the day, and
        // staff are told on the day's own credit. Nothing is clamped.
        boolean festivalOutside = todo.contains(CreditType.FESTIVAL_WORK) && rules.festival() != null
                && rules.festival().outsideLimits();
        if (festivalOutside) {
            todo.remove(CreditType.FESTIVAL_WORK);
        }
        if (todo.isEmpty()) {
            raiseFestivalOutside(request, rules, List.of());
            return 0;
        }
        boolean hold = request.trial().holdCredits();
        YearMonth month = payrollMonth.month();
        RunningTotals.Month totals = hold
                ? runningTotals.peek(request.workerId(), month, rules.cappedRowIds())
                : runningTotals.lock(request.workerId(), month, rules.cappedRowIds());

        // A HELD credit isn't added to the totals until its release, which adds it as saved (AI-14), so the unpaid
        // trial's HELD credits of the payroll month count for each credit worked out here: a HELD one (else every held
        // day of the month would see the same headroom) and a payable one, made once the trial is passed while some are
        // still held (the passing day's own credit, or one racing it): their release must still fit under the ceiling
        // (plan §18 AP-2). Without an unpaid trial nothing is ever held.
        Map<UUID, BigDecimal> heldSoFar = request.trial().paid() ? Map.of()
                : heldInPayrollMonth(statutoryLines, assignmentId, month, rules.cappedRowIds());

        // One moment for all the day's credits: a credit that starts RELEASED is released at it.
        Instant writtenAt = clock.instant();
        List<PayrollCredit> saved = new ArrayList<>();
        boolean anyEpf = false;
        boolean anyEsic = false;
        // A worked festival on a week-off (AY-8) has both extras planned, but only the higher one is paid: worked out
        // once, at the first of the two in the plan; the other is then passed over.
        boolean bothExtras = todo.contains(CreditType.WEEK_OFF_WORK) && todo.contains(CreditType.FESTIVAL_WORK);
        boolean extraChosen = false;
        for (CreditType planType : todo) {
            Map<UUID, BigDecimal> already = plus(totals.already(), heldSoFar);
            CreditType type = planType;
            PayResult result;
            if (bothExtras && dayOffExtra(planType)) {
                if (extraChosen) {
                    continue;
                }
                extraChosen = true;
                PayResult weekOff = calculated(CreditType.WEEK_OFF_WORK, rules, already, date);
                PayResult festival = calculated(CreditType.FESTIVAL_WORK, rules, already, date);
                // The higher of the two extras, Festival Work on a tie.
                boolean festivalWins = festival.totals().total().compareTo(weekOff.totals().total()) >= 0;
                type = festivalWins ? CreditType.FESTIVAL_WORK : CreditType.WEEK_OFF_WORK;
                result = festivalWins ? festival : weekOff;
            } else {
                result = calculated(type, rules, already, date);
            }
            if (type.extraPay() && result.totals().total().signum() == 0) {
                continue;
            }
            LineTotals lineTotals = LineTotals.of(result);
            boolean dayCredit = type == CreditType.DAY || type == CreditType.SALARY_DAY;
            CreditDeductions.Applied applied = CreditDeductions.Applied.NONE;
            if (dayCredit && request.day().kind() == DayKind.WORKED) {
                // A deduction belongs to this assignment (plan §18 AX), whose lock is held, and take() locks its rows.
                // The worker lock is kept as before: one worker's deductions are taken one credit at a time.
                credits.lockAssignment(workerLockKey(request.workerId()));
                applied = deductions.take(assignmentId, request.workerId(), date,
                        lineTotals.gross().subtract(lineTotals.fund()), result.minimumWageFloor());
            }

            PayrollCredit credit = credits.save(new PayrollCredit(new PayrollCredit.Draft(assignmentId,
                    request.workerId(), request.companyId(), request.day().attendanceId(), date, month, type,
                    request.trial().inTrialWindow(), rules.terms().vacancyPayStructureId(),
                    rules.terms().payStructureVersionId(), rules.minimumWageRateId(),
                    rules.snapshotJson(type.engineKind(), already), lineTotals.gross(), lineTotals.workerStatutory(),
                    lineTotals.companyStatutory(), lineTotals.fund(), applied.applied(),
                    result.minWageTopUp() == null ? BigDecimal.ZERO : result.minWageTopUp(), result.lowDay(),
                    type == CreditType.OVERTIME ? request.day().overtimeMinutes() : null, request.vacancyType(), hold,
                    payrollMonth.earningsClosed(), exitReleased, writtenAt)));
            Set<String> savedCategories = saveLines(credit.getId(), result, rules);
            deductions.save(credit.getId(), applied);
            if (hold) {
                heldSoFar = plus(heldSoFar, cappedAmounts(result, rules.cappedRowIds()));
            } else {
                totals.add(result);
            }
            raiseCreditAnomalies(credit, applied);
            anyEpf |= savedCategories.contains(EPF);
            anyEsic |= savedCategories.contains(ESIC);
            saved.add(credit);
        }
        if (festivalOutside) {
            raiseFestivalOutside(request, rules, saved);
        }
        if (!saved.isEmpty()) {
            raiseWorkerAnomalies(request, rules, anyEpf, anyEsic);
            // The payroll month's net (AS-62), once the day's credits are saved: the last step, after every lock.
            monthNetCheck.checkPosted(saved);
        }
        return saved.size();
    }

    /**
     * Makes an assignment's HELD credits payable (its unpaid trial passed). Each moves into the first month from its
     * payroll month on that isn't fully closed (AJ-17): every such month is locked first, oldest first, before any
     * running total. Then, target month by target month (oldest first), that month's capped running totals are locked
     * and the held credits' capped statutory lines applied as saved (no recompute), and each credit is released into
     * the month by the start rule (see the class Javadoc): RELEASED at once for Daily, Hourly and Piece Rate; for
     * Salary, RELEASED with its month when that month is already released, else RELEASED at the exit when the
     * assignment's exit marker (read once, under the assignment lock) covers the credit's own day, else PENDING.
     *
     * <p>The HELD credits include any HELD corrections (plan §18 AS), whose lines may be negative: the lines are
     * applied signed, netted per row so the order of the credits never matters, and a total never goes below zero.
     * A shortfall is logged and raised as RELEASE_SHORTFALL on the first credit released into that month, naming the
     * components and amounts (plan §18 AS-63). Last, each month released into is checked for a net below zero (AS-62,
     * {@link MonthNetCheck}).</p>
     */
    @Override
    @Transactional
    public void releaseHeldCredits(UUID vacancyApplicationId) {
        credits.lockAssignment(lockKey(vacancyApplicationId));
        List<PayrollCredit> held = credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(
                vacancyApplicationId, PayrollCreditStatus.HELD);
        if (held.isEmpty()) {
            return;
        }
        // The exit marker, under the assignment lock and before the month locks (the lock order); only Salary pay waits
        // for an exit, so a Daily, Hourly or Piece Rate trial never reads it.
        Optional<PayrollExitRelease> exit = held.stream().anyMatch(c -> c.getVacancyType() == PayStructureType.SALARY)
                ? exitReleases.findByVacancyApplicationId(vacancyApplicationId) : Optional.empty();
        Map<UUID, List<PayrollCreditStatutory>> linesByCredit = new LinkedHashMap<>();
        statutoryLines.findByPayrollCreditIdIn(held.stream().map(PayrollCredit::getId).toList())
                .forEach(l -> linesByCredit.computeIfAbsent(l.getPayrollCreditId(), k -> new ArrayList<>()).add(l));
        List<UUID> cappedRowIds = statutoryRates.ceilingComponentIds(linesByCredit.values().stream()
                .flatMap(List::stream).map(PayrollCreditStatutory::getStatutoryComponentRateId).distinct().toList());

        // Every month lock before any running-total lock (the lock order). The source months are walked oldest first
        // and each walk only moves forward, so the months are locked in ascending order.
        UUID companyId = held.get(0).getCompanyId();
        Map<YearMonth, PayrollMonths.OpenMonth> targetOf = new HashMap<>();
        for (YearMonth source : new TreeSet<>(held.stream().map(PayrollCredit::getPayrollYearMonth).toList())) {
            targetOf.put(source, payrollMonths.lockOpenMonth(companyId, source));
        }

        // By target month, oldest first: two source months that land in the same month are added and released together
        // (the month stays locked, so both walks read the same state and close there).
        Map<PayrollMonths.OpenMonth, List<PayrollCredit>> byTarget =
                new TreeMap<>(Comparator.comparing(PayrollMonths.OpenMonth::month));
        for (PayrollCredit credit : held) {
            byTarget.computeIfAbsent(targetOf.get(credit.getPayrollYearMonth()), k -> new ArrayList<>()).add(credit);
        }
        UUID workerId = held.get(0).getWorkerId();
        Instant releasedAt = clock.instant();
        for (Map.Entry<PayrollMonths.OpenMonth, List<PayrollCredit>> entry : byTarget.entrySet()) {
            PayrollMonths.OpenMonth target = entry.getKey();
            if (!cappedRowIds.isEmpty()) {
                List<RunningTotals.Month.Line> lines = entry.getValue().stream()
                        .flatMap(c -> linesByCredit.getOrDefault(c.getId(), List.of()).stream())
                        .map(l -> new RunningTotals.Month.Line(l.getStatutoryComponentId(), l.getBaseAmount(),
                                l.getAmount()))
                        .toList();
                Map<UUID, PayrollRunningTotal.Shortfall> shortfall =
                        runningTotals.lock(workerId, target.month(), cappedRowIds).applySigned(lines);
                if (!shortfall.isEmpty()) {
                    // Only a HELD correction's negative lines can do this: paid in a later month than its original,
                    // it is released into another month than the original, alone (plan §18 AS-27, AS-39). Its
                    // snapshot can't change any more, so the log names the credits, and the worklist keeps the
                    // lasting record (AS-63).
                    List<UUID> released = entry.getValue().stream().map(PayrollCredit::getId).toList();
                    log.warn("Releasing credits {} into {} for worker {} could not take {} off the running totals"
                            + " (they stay at zero)", released, target.month(), workerId, shortfall);
                    raiseReleaseShortfall(entry.getValue(), target.month(), shortfall, linesByCredit);
                }
            }
            entry.getValue().forEach(c -> c.release(target.month(), target.earningsClosed(),
                    exit.map(m -> m.coversDay(c.getCreditDate())).orElse(false), releasedAt));
        }
        // Each month released into (AS-62), oldest first: the last step, after every lock.
        monthNetCheck.checkPosted(held);
    }

    /**
     * Releases the assignment's Salary pay still PENDING at the worker's exit (plan §18 AJ-21, AR-10, AR-11): every
     * day when the assignment ended ({@code releasedThrough} {@code null}), or the days up to its vacancy's end date
     * once that date has passed. The exit is recorded first, in the assignment's exit marker, so a credit written later
     * for a covered day (a forgotten check-out approved after the exit, say) starts RELEASED instead of PENDING.
     *
     * <p>In the lock order (see the class Javadoc): the assignment lock; then the marker - when it already covers the
     * request nothing more happens and 0 is returned (a repeat, an outbox retry, or the exit listener and the walk
     * racing each other); else it is written, or widened (never narrowed: an ENDED marker stays ENDED, a date only moves
     * later); then the distinct months the covered PENDING credits are paid in, locked in shared mode oldest first, so
     * a month's release running at the same moment either finishes first or waits; then ONE bulk UPDATE moves those
     * credits to RELEASED, release kind EXIT, stamped now by the system. They stay in their payroll months.</p>
     *
     * @param releasedThrough {@code null} when the assignment ended (every credit it has or gets is released), else the
     *                        vacancy's end date that has passed (credits for days up to it)
     * @return how many credits were released: 0 for a repeat, or when nothing covered was Pending
     * @throws IllegalStateException when called inside a REPEATABLE READ or SERIALIZABLE transaction, before any lock
     */
    @Override
    @Transactional
    public int releaseAtExit(UUID vacancyApplicationId, LocalDate releasedThrough) {
        ReadCommittedGuard.requireAtMostReadCommitted("The exit release");
        credits.lockAssignment(lockKey(vacancyApplicationId));
        Optional<PayrollExitRelease> existing = exitReleases.findByVacancyApplicationId(vacancyApplicationId);
        if (existing.isPresent() && existing.get().covers(releasedThrough)) {
            return 0;
        }
        PayrollExitRelease marker;
        if (existing.isPresent()) {
            marker = existing.get();
            marker.widenTo(releasedThrough);
        } else {
            marker = PayrollExitRelease.of(vacancyApplicationId, releasedThrough);
        }
        exitReleases.save(marker);

        // One assignment pays into one company; its Pending credits can't change meanwhile (every writer of them holds
        // the assignment lock), and a month release only turns PENDING into RELEASED, which the UPDATE re-checks.
        List<CompanyMonth> months = credits.findPendingMonthsOfAssignment(vacancyApplicationId, releasedThrough);
        if (months.isEmpty()) {
            return 0;
        }
        payrollMonths.lockShared(months.get(0).getCompanyId(),
                months.stream().map(m -> YearMonth.from(m.getPayrollMonth())).toList());
        // Wallet slice 3: the worker, when the Pending pay released adds up below zero in some month.
        List<UUID> lowered = releasedPay.loweredByExitRelease(vacancyApplicationId, releasedThrough);
        int released = credits.releasePendingOfAssignment(vacancyApplicationId, releasedThrough, clock.instant(),
                SYSTEM_AUDITOR);
        releasedPay.afterRelease(lowered, ReleasedPayWatch.EXIT_RELEASE);
        log.info("Released {} Pending credit(s) of assignment {} at the worker's exit ({})", released,
                vacancyApplicationId, releasedThrough == null ? "the assignment ended"
                        : "the vacancy ended on " + releasedThrough);
        return released;
    }

    /**
     * Ends an assignment's HELD credits: its unpaid trial was not passed when it finished. Nothing is added anywhere.
     * A forfeited credit is never paid, so the one-time deductions it took part of are owed again (plan §18 AX).
     */
    @Override
    @Transactional
    public void forfeitHeldCredits(UUID vacancyApplicationId) {
        credits.lockAssignment(lockKey(vacancyApplicationId));
        List<PayrollCredit> held = credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(vacancyApplicationId,
                PayrollCreditStatus.HELD);
        held.forEach(PayrollCredit::forfeit);
        if (!held.isEmpty()) {
            deductions.reopenAfterForfeit(held.stream().map(PayrollCredit::getId).toList());
        }
    }

    /**
     * Posts what a Salary month's month-end adjustment still owes (step 2b), in the caller's READ COMMITTED
     * transaction: worked out and saved by {@link MonthEndAdjuster}, which takes the assignment lock before it reads
     * anything, the facts included.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public MonthEndAdjustmentResult postMonthEndAdjustment(UUID vacancyApplicationId, YearMonth workMonth,
                                                           MonthEndAdjustmentTrigger trigger,
                                                           SalaryMonthFactsSource facts) {
        return monthEndAdjuster.post(vacancyApplicationId, workMonth, trigger, facts);
    }

    /**
     * The credits a day gets, in the order they're worked out: the day credit first (its statutory rows use the month's
     * totals before any Extra Pay credit of the same day). An absence gets none (plan §18 AS: only a correction sends
     * one, and every credit the day had is reversed). A correction asks the same question of the corrected facts, so a
     * corrected day is planned exactly like the day itself.
     *
     * @throws IllegalArgumentException for a day that can't happen: a paid day off of a non-Salary vacancy, or an
     *                                  absence on a Salary week-off (a week-off is paid whether or not the worker
     *                                  came, AI-3, so its corrected facts are a paid day off)
     */
    static List<CreditType> plan(PayrollIngestionRequest request) {
        PayrollIngestionRequest.Day day = request.day();
        boolean salary = request.vacancyType() == PayStructureType.SALARY;
        List<CreditType> kinds = new ArrayList<>();
        if (day.kind() == DayKind.ABSENT) {
            // Refused rather than planned as nothing: reversing a Salary week-off's or festival's pay would break AI-3
            // (and AY-5).
            if (salary && day.dayOff()) {
                throw new IllegalArgumentException("A Salary week-off or festival is paid whether or not the worker"
                        + " came: send it as a paid day off, not as an absence");
            }
            return kinds;
        }
        if (day.kind() == DayKind.PAID_DAY_OFF) {
            if (!salary) {
                throw new IllegalArgumentException("Only a Salary vacancy pays a day off");
            }
            kinds.add(CreditType.SALARY_DAY);
            return kinds;
        }
        // A worked day with no minute inside the shift (checked in after the shift ended) earns nothing for its time:
        // its share is 0 (plan §18 AJ-8), so it has no day or week-off credit and only its overtime can still be paid.
        // Two exceptions: Piece Rate is paid per approved unit, whenever they were made; and a Salary week-off or
        // festival is paid whole whether or not the worker came (AI-3, AY-5), so its Salary day stays.
        boolean pieceRate = request.vacancyType() == PayStructureType.PIECE_RATE;
        boolean timePaid = day.anyTimeInShift() || pieceRate;
        if (timePaid || (salary && day.dayOff())) {
            kinds.add(salary ? CreditType.SALARY_DAY : CreditType.DAY);
        }
        // Week-off Work only when it is payable now: while its decision waits, the day is sent again once it is
        // decided; a rejected one pays the hours only (AJ-14, AL-3).
        if (day.weekOff() && timePaid && day.weekOffWorkPayable()) {
            kinds.add(CreditType.WEEK_OFF_WORK);
        }
        // Festival Work likewise (step 2f, AY-8); when both are planned, ingestDay pays the higher one only.
        if (day.festival() && timePaid && day.festivalWorkPayable()) {
            kinds.add(CreditType.FESTIVAL_WORK);
        }
        if (request.overtimeAllowed() && day.overtimeMinutes() != null && day.overtimeMinutes() > 0) {
            kinds.add(CreditType.OVERTIME);
        }
        return kinds;
    }

    /** Saves the credit's earning and statutory lines; returns the statutory category codes it has lines in. */
    private Set<String> saveLines(UUID creditId, PayResult result, CreditRules rules) {
        List<PayrollCreditEarning> earningRows = result.lines().stream()
                .filter(l -> l.amount().signum() != 0)
                .map(l -> PayrollCreditEarning.component(creditId, l))
                .toList();
        earnings.saveAll(earningRows);
        List<PayrollCreditStatutory> statutoryRows = new ArrayList<>();
        Set<String> categories = new HashSet<>();
        for (PayResult.StatutoryRow row : result.statutoryRows()) {
            if (row.base().signum() == 0 && row.amount().signum() == 0 && row.note() == null) {
                continue; // nothing to explain (e.g. an overtime credit, which has no statutory base)
            }
            UUID rateId = rules.rateIdOf(row.componentId()).orElseThrow(() -> new IllegalStateException(
                    "No rate row for statutory component " + row.componentId() + " in the law used"));
            statutoryRows.add(new PayrollCreditStatutory(creditId, row.componentId(), rateId, row.paidBy(), row.base(),
                    row.amount(), row.note()));
            categories.add(row.categoryCode());
        }
        statutoryLines.saveAll(statutoryRows);
        return categories;
    }

    /**
     * The credit type in words, for messages, where it sits mid-sentence ("the Salary day credit of …"; a correction's
     * and the month-end adjustment's messages use it too).
     */
    static String label(CreditType type) {
        return switch (type) {
            case DAY -> "day";
            case SALARY_DAY -> "Salary day";
            case OVERTIME -> "overtime";
            case WEEK_OFF_WORK -> "week-off work";
            case FESTIVAL_WORK -> "festival work";
            case CORRECTION -> "correction";
            case MONTH_END_ADJUSTMENT -> "month-end adjustment";
            case ROUNDING -> "rounding";
        };
    }

    private void raiseCreditAnomalies(PayrollCredit credit, CreditDeductions.Applied applied) {
        if (applied.capped()) {
            raiseOnCredit(credit, PayrollAnomalyType.DEDUCTION_CAPPED, "Requested deductions of "
                    + PayText.inr(applied.requested()) + " capped to " + PayText.inr(applied.applied()) + " by the "
                    + applied.wallText() + ".");
        }
        if (credit.getNetAmount().signum() < 0) {
            raiseOnCredit(credit, PayrollAnomalyType.NEGATIVE_NET, "Net amount for this credit is negative: "
                    + PayText.inr(credit.getNetAmount()));
        }
    }

    /**
     * RELEASE_SHORTFALL (plan §18 AS-63, the lasting record of AS-39): a trial's release couldn't take part of the
     * released lines' amounts off a month's running totals, which stay at zero. Raised on the first credit released
     * into the month, naming each component with the amount it couldn't take off (the names come from the rate rows the
     * released lines point at; this path is rare, so it reads them only here). Only an amount shortfall is raised: the
     * running total's {@code baseUsed} is kept for information and feeds no figure, so a component that fell short only
     * on its wages (a capped line's refund carries wages and no amount) stays in the caller's WARN log alone, and
     * nothing is raised when every component is such a case (the 2a-2 review: the text showed it as "₹0.00").
     */
    private void raiseReleaseShortfall(List<PayrollCredit> released, YearMonth month,
                                       Map<UUID, PayrollRunningTotal.Shortfall> allShortfalls,
                                       Map<UUID, List<PayrollCreditStatutory>> linesByCredit) {
        Map<UUID, PayrollRunningTotal.Shortfall> shortfall = new LinkedHashMap<>();
        allShortfalls.forEach((componentId, s) -> {
            if (s.amount().signum() != 0) {
                shortfall.put(componentId, s);
            }
        });
        if (shortfall.isEmpty()) {
            return;
        }
        List<UUID> rateIds = released.stream()
                .flatMap(c -> linesByCredit.getOrDefault(c.getId(), List.of()).stream())
                .filter(l -> shortfall.containsKey(l.getStatutoryComponentId()))
                .map(PayrollCreditStatutory::getStatutoryComponentRateId)
                .distinct()
                .toList();
        Map<UUID, String> names = new HashMap<>();
        statutoryRates.details(rateIds).values()
                .forEach(rate -> names.putIfAbsent(rate.statutoryComponentId(), rate.name()));
        String components = shortfall.entrySet().stream()
                .map(e -> names.getOrDefault(e.getKey(), "statutory component " + e.getKey()) + ": "
                        + PayText.inr(e.getValue().amount()))
                .collect(Collectors.joining(", "));
        raiseOnCredit(released.get(0), PayrollAnomalyType.RELEASE_SHORTFALL, "Releasing " + released.size()
                + " trial credit(s) into " + MONTH_NAME.format(month) + " couldn't take " + components
                + " off the month's running totals; they stay at zero. Check that month's PF/ESIC figures.");
    }

    /** Whether {@code type} is one of the two day-off extras, of which a day pays one (AY-8). */
    static boolean dayOffExtra(CreditType type) {
        return type == CreditType.WEEK_OFF_WORK || type == CreditType.FESTIVAL_WORK;
    }

    /** One credit worked out by the engine; an engine error or a line below zero refuses the day. */
    private static PayResult calculated(CreditType type, CreditRules rules, Map<UUID, BigDecimal> already,
                                        LocalDate date) {
        PayResult result = PayCalculator.calculate(rules.input(type.engineKind(), already));
        if (result.error() != null) {
            throw new BusinessRuleException("Can't work out the " + label(type) + " credit for "
                    + PayText.date(date) + ": " + result.error());
        }
        if (result.belowZero()) {
            throw new BusinessRuleException("Can't work out the " + label(type) + " credit for "
                    + PayText.date(date) + ": a pay line comes out below zero. Check the vacancy's Pay Structure.");
        }
        return result;
    }

    /**
     * FESTIVAL_OUTSIDE_LIMITS (AY-3) on the day's own credit (its day or Salary day credit, saved now or before), once:
     * the day is sent again on each later event, and the anomaly is not raised again. Logged when the day has no such
     * credit (it can't happen: Festival Work is planned only with one).
     */
    private void raiseFestivalOutside(PayrollIngestionRequest request, CreditRules rules, List<PayrollCredit> saved) {
        UUID assignmentId = request.vacancyApplicationId();
        LocalDate date = request.day().date();
        PayrollCredit base = saved.stream().filter(c -> isDayCredit(c.getCreditType())).findFirst()
                .or(() -> credits.findDayChain(assignmentId, date).stream()
                        .filter(c -> !c.isCorrection() && isDayCredit(c.getCreditType()))
                        .findFirst())
                .orElse(null);
        CreditRulesLoader.FestivalPay festival = rules.festival();
        if (base == null) {
            log.error("Festival {} of {} is outside the Festival Pay limits of assignment {}'s pay terms, and the day"
                    + " has no day credit to raise it on", festival.festivalId(), date, assignmentId);
            return;
        }
        if (anomalies.existsByPayrollCreditIdAndAnomalyType(base.getId(), PayrollAnomalyType.FESTIVAL_OUTSIDE_LIMITS)) {
            return;
        }
        raiseOnCredit(base, PayrollAnomalyType.FESTIVAL_OUTSIDE_LIMITS, "No Festival Pay for " + festival.name()
                + " on " + PayText.date(date) + ": its multiplier " + FestivalPayLimits.times(festival.multiplier())
                + " is outside the Festival Pay limits of the vacancy's pay terms that day ("
                + FestivalPayLimits.text(festival.lower(), festival.upper()) + "). Pay it by hand if it is owed.");
    }

    private static boolean isDayCredit(CreditType type) {
        return type == CreditType.DAY || type == CreditType.SALARY_DAY;
    }

    /** Raises a credit-level anomaly on {@code credit} (its worker and company), its details cut to fit. */
    private void raiseOnCredit(PayrollCredit credit, PayrollAnomalyType type, String details) {
        anomalies.save(new PayrollAnomaly(credit.getWorkerId(), credit.getCompanyId(), credit.getId(), type,
                clock.instant(), PayrollAnomaly.fitText(details)));
    }

    /** The worker's data gaps payroll noticed (AI-17), each raised once until it's resolved. */
    private void raiseWorkerAnomalies(PayrollIngestionRequest request, CreditRules rules, boolean anyEpf,
                                      boolean anyEsic) {
        if (anyEpf && !rules.profile().hasUanNumber()) {
            raiseOnce(request, PayrollAnomalyType.MISSING_UAN, "No UAN number on file for this worker.");
        }
        if (anyEsic && !rules.profile().hasEsicNumber()) {
            raiseOnce(request, PayrollAnomalyType.MISSING_ESIC, "No ESIC number on file for this worker.");
        }
        if (rules.profile().dateOfBirth() == null) {
            raiseOnce(request, PayrollAnomalyType.MISSING_DOB, "No date of birth on file for this worker, so the"
                    + " statutory age rules (e.g. EPS stops at 58) used age 0.");
        }
    }

    private void raiseOnce(PayrollIngestionRequest request, PayrollAnomalyType type, String details) {
        anomalies.raiseWorkerLevelOnce(request.workerId(), request.companyId(), type.name(), clock.instant(), details);
    }

    /** The assignment's advisory lock key: the two halves of its id folded together. */
    static long lockKey(UUID vacancyApplicationId) {
        return vacancyApplicationId.getMostSignificantBits() ^ vacancyApplicationId.getLeastSignificantBits();
    }

    /** The worker's deductions lock key: the folded id, moved by a constant so it never equals an assignment's key. */
    static long workerLockKey(UUID workerId) {
        return lockKey(workerId) ^ WORKER_LOCK_SALT;
    }

    /**
     * What the assignment's HELD credits of the payroll month already took on each capped row (their statutory lines'
     * net amounts: HELD corrections included). A new credit and a correction both count them against the month's
     * ceiling while the trial waits (plan §18 AP-2), because their release adds them as saved.
     */
    static Map<UUID, BigDecimal> heldInPayrollMonth(PayrollCreditStatutoryRepository statutoryLines,
                                                    UUID assignmentId, YearMonth payrollMonth,
                                                    List<UUID> cappedRowIds) {
        if (cappedRowIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, BigDecimal> sums = new HashMap<>();
        for (Object[] row : statutoryLines.sumHeldByComponent(assignmentId, payrollMonth.atDay(1), cappedRowIds)) {
            sums.put((UUID) row[0], (BigDecimal) row[1]);
        }
        return sums;
    }

    /** A result's amounts on the capped rows. */
    private static Map<UUID, BigDecimal> cappedAmounts(PayResult result, List<UUID> cappedRowIds) {
        Map<UUID, BigDecimal> amounts = new HashMap<>();
        for (PayResult.StatutoryRow row : result.statutoryRows()) {
            if (cappedRowIds.contains(row.componentId())) {
                amounts.merge(row.componentId(), row.amount(), BigDecimal::add);
            }
        }
        return amounts;
    }

    /** Two per-row amount maps added together (a new map). */
    private static Map<UUID, BigDecimal> plus(Map<UUID, BigDecimal> a, Map<UUID, BigDecimal> b) {
        if (b.isEmpty()) {
            return a;
        }
        Map<UUID, BigDecimal> sum = new HashMap<>(a);
        b.forEach((id, amount) -> sum.merge(id, amount, BigDecimal::add));
        return sum;
    }

    /**
     * A credit's totals, each the sum of its own (6-decimal) lines: gross = every earning line, fund = the lines sent to
     * a fund, worker / company statutory = the statutory rows each pays. The engine's own totals are the same before
     * its 6-decimal rounding; summing the saved lines keeps every credit explained by its lines to the paisa fraction.
     */
    record LineTotals(BigDecimal gross, BigDecimal fund, BigDecimal workerStatutory, BigDecimal companyStatutory) {

        static LineTotals of(PayResult result) {
            BigDecimal gross = BigDecimal.ZERO;
            BigDecimal fund = BigDecimal.ZERO;
            for (PayResult.Line line : result.lines()) {
                gross = gross.add(line.amount());
                if (line.goesTo() == PayDestination.FUND) {
                    fund = fund.add(line.amount());
                }
            }
            BigDecimal worker = BigDecimal.ZERO;
            BigDecimal company = BigDecimal.ZERO;
            for (PayResult.StatutoryRow row : result.statutoryRows()) {
                if (row.paidBy() == PaidBy.WORKER) {
                    worker = worker.add(row.amount());
                } else {
                    company = company.add(row.amount());
                }
            }
            return new LineTotals(gross, fund, worker, company);
        }
    }
}
