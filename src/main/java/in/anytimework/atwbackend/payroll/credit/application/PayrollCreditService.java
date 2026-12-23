package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.credit.application.CreditRulesLoader.CreditRules;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.CreditedDay;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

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
 * first later month that isn't fully closed. A credit made while its payroll month's earnings are closed starts
 * EARNINGS_CLOSED. The running totals (the PF wage ceiling) are the payroll month's.</p>
 *
 * <p><b>Trial</b>: a credit of an unpaid trial that hasn't passed is saved HELD in a provisional payroll month. It is
 * worked out against that month's running totals plus the same trial's earlier held days of that month, but doesn't
 * add to the totals; release moves it into the first month from there on that isn't fully closed and adds it there,
 * as saved (AI-14). Forfeit ends it. An OPEN credit of an assignment whose unpaid trial still has HELD credits in its
 * payroll month (the trial was passed a moment ago; their release follows) is worked out against them too, so that
 * release still fits under the ceiling (plan §18 AP-2).</p>
 *
 * <p><b>Concurrency</b>: the ONE global lock order (plan §18 AP-6; attendance's {@code CreditedDayLock} holds the
 * same text): the assignment's day lock (attendance) -> the attendance row (FOR UPDATE) -> its attendance_approval
 * rows -> payroll's assignment advisory lock -> the payroll month shared lock(s), ascending -> the worker's statutory
 * eligibility rows -> the worker's running-total rows for the payroll month -> the worker's deduction lock. Release
 * and forfeit: the assignment lock -> the month locks -> the running totals. A month close: its month's exclusive lock
 * -> its payroll_month_close row -> that month's credits. A path may skip a lock, never take one out of order, and
 * never takes the day lock while holding a row lock or a payroll lock; so two writers never wait for each other in a
 * circle. Payroll itself never locks attendance. The assignment lock means a check-out, an approval and a retry can't
 * both credit a day; the deduction lock that a recurring deduction is charged once a date even when two assignments
 * are credited at once (one-time deductions are also claimed atomically). Each day is its own transaction, so a
 * failing day keeps the days before it.</p>
 */
@Service
public class PayrollCreditService implements PayrollCreditIngestionService {

    private static final String EPF = "EPF";
    private static final String ESIC = "ESIC";
    /** Keeps a worker's lock key apart from an assignment's (both are folded UUIDs). */
    private static final long WORKER_LOCK_SALT = 0x5741474553L;

    private final PayrollCreditRepository credits;
    private final PayrollCreditEarningRepository earnings;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final CreditRulesLoader rulesLoader;
    private final RunningTotals runningTotals;
    private final PayrollMonths payrollMonths;
    private final CreditDeductions deductions;
    private final PayrollAnomalyRepository anomalies;
    private final StatutoryRateReader statutoryRates;
    private final Clock clock;

    PayrollCreditService(PayrollCreditRepository credits, PayrollCreditEarningRepository earnings,
                         PayrollCreditStatutoryRepository statutoryLines, CreditRulesLoader rulesLoader,
                         RunningTotals runningTotals, PayrollMonths payrollMonths, CreditDeductions deductions,
                         PayrollAnomalyRepository anomalies, StatutoryRateReader statutoryRates, Clock clock) {
        this.credits = credits;
        this.earnings = earnings;
        this.statutoryLines = statutoryLines;
        this.rulesLoader = rulesLoader;
        this.runningTotals = runningTotals;
        this.payrollMonths = payrollMonths;
        this.deductions = deductions;
        this.anomalies = anomalies;
        this.statutoryRates = statutoryRates;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasHeldCredits(UUID vacancyApplicationId) {
        return credits.existsByVacancyApplicationIdAndStatus(vacancyApplicationId, PayrollCreditStatus.HELD);
    }

    /** Any credit on the date, of any type and in any status (the credited-day lock, plan §18 AJ-16). */
    @Override
    @Transactional(readOnly = true)
    public boolean hasCreditOn(UUID vacancyApplicationId, LocalDate date) {
        return credits.existsByVacancyApplicationIdAndCreditDate(vacancyApplicationId, date);
    }

    /** The credited dates of each assignment between two dates, in one query; none for no assignment. */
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
     * only that extra credit (spec §3.3). The credits count in the payroll month picked for the work date (see the
     * class Javadoc); a day with nothing left to make takes no month lock.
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
        List<CreditType> todo = planned.stream().filter(t -> !existing.contains(t)).toList();
        if (todo.isEmpty()) {
            return 0;
        }

        // The month the day's credits are paid in (AJ-17): locked before the rules and the totals (the lock order).
        PayrollMonths.OpenMonth payrollMonth = payrollMonths.lockOpenMonth(request.companyId(), YearMonth.from(date));
        CreditRules rules = rulesLoader.load(request);
        boolean hold = request.trial().holdCredits();
        YearMonth month = payrollMonth.month();
        RunningTotals.Month totals = hold
                ? runningTotals.peek(request.workerId(), month, rules.cappedRowIds())
                : runningTotals.lock(request.workerId(), month, rules.cappedRowIds());

        // A HELD credit isn't added to the totals until its release, which adds it as saved (AI-14), so the unpaid
        // trial's HELD credits of the payroll month count for each credit worked out here: a HELD one (else every held
        // day of the month would see the same headroom) and an OPEN one, made once the trial is passed while some are
        // still held (the passing day's own credit, or one racing it): their release must still fit under the ceiling
        // (plan §18 AP-2). Without an unpaid trial nothing is ever held.
        Map<UUID, BigDecimal> heldSoFar = request.trial().paid() ? Map.of()
                : heldInPayrollMonth(assignmentId, month, rules.cappedRowIds());

        int created = 0;
        boolean anyEpf = false;
        boolean anyEsic = false;
        for (CreditType type : todo) {
            Map<UUID, BigDecimal> already = plus(totals.already(), heldSoFar);
            PayResult result = PayCalculator.calculate(rules.input(type.engineKind(), already));
            if (result.error() != null) {
                throw new BusinessRuleException("Can't work out the " + label(type) + " credit for "
                        + PayText.date(date) + ": " + result.error());
            }
            if (result.belowZero()) {
                throw new BusinessRuleException("Can't work out the " + label(type) + " credit for "
                        + PayText.date(date) + ": a pay line comes out below zero. Check the vacancy's Pay Structure.");
            }
            if (type.extraPay() && result.totals().total().signum() == 0) {
                continue;
            }
            LineTotals lineTotals = LineTotals.of(result);
            boolean dayCredit = type == CreditType.DAY || type == CreditType.SALARY_DAY;
            CreditDeductions.Applied applied = CreditDeductions.Applied.NONE;
            if (dayCredit && request.day().kind() == DayKind.WORKED) {
                // One worker's deductions are taken one credit at a time across all their assignments, so a recurring
                // deduction can't be charged twice on a date by two assignments credited at the same moment.
                credits.lockAssignment(workerLockKey(request.workerId()));
                applied = deductions.take(request.workerId(), request.companyId(), date,
                        lineTotals.gross().subtract(lineTotals.fund()), result.minimumWageFloor());
            }

            PayrollCredit credit = credits.save(new PayrollCredit(new PayrollCredit.Draft(assignmentId,
                    request.workerId(), request.companyId(), request.day().attendanceId(), date, month, type,
                    request.trial().inTrialWindow(), rules.terms().vacancyPayStructureId(),
                    rules.terms().payStructureVersionId(), rules.minimumWageRateId(),
                    rules.snapshotJson(type.engineKind(), already), lineTotals.gross(), lineTotals.workerStatutory(),
                    lineTotals.companyStatutory(), lineTotals.fund(), applied.applied(),
                    result.minWageTopUp() == null ? BigDecimal.ZERO : result.minWageTopUp(), result.lowDay(),
                    type == CreditType.OVERTIME ? request.day().overtimeMinutes() : null, hold,
                    hold ? null : payrollMonth.earningsCloseId())));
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
            created++;
        }
        if (created > 0) {
            raiseWorkerAnomalies(request, rules, anyEpf, anyEsic);
        }
        return created;
    }

    /**
     * Makes an assignment's HELD credits payable (its unpaid trial passed). Each moves into the first month from its
     * payroll month on that isn't fully closed (AJ-17): every such month is locked first, oldest first, before any
     * running total. Then, target month by target month (oldest first), that month's capped running totals are locked
     * and the held credits' capped statutory lines added as saved (no recompute), and each credit is released into the
     * month: OPEN, or EARNINGS_CLOSED with the month's close when its earnings are closed.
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
        for (Map.Entry<PayrollMonths.OpenMonth, List<PayrollCredit>> entry : byTarget.entrySet()) {
            PayrollMonths.OpenMonth target = entry.getKey();
            if (!cappedRowIds.isEmpty()) {
                List<RunningTotals.Month.Line> lines = entry.getValue().stream()
                        .flatMap(c -> linesByCredit.getOrDefault(c.getId(), List.of()).stream())
                        .map(l -> new RunningTotals.Month.Line(l.getStatutoryComponentId(), l.getBaseAmount(),
                                l.getAmount()))
                        .toList();
                runningTotals.lock(workerId, target.month(), cappedRowIds).add(lines);
            }
            entry.getValue().forEach(c -> c.release(target.month(), target.earningsCloseId()));
        }
    }

    /** Ends an assignment's HELD credits: its unpaid trial was not passed when it finished. Nothing is added anywhere. */
    @Override
    @Transactional
    public void forfeitHeldCredits(UUID vacancyApplicationId) {
        credits.lockAssignment(lockKey(vacancyApplicationId));
        credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(vacancyApplicationId, PayrollCreditStatus.HELD)
                .forEach(PayrollCredit::forfeit);
    }

    /**
     * The credits a day gets, in the order they're worked out: the day credit first (its statutory rows use the month's
     * totals before any Extra Pay credit of the same day).
     */
    static List<CreditType> plan(PayrollIngestionRequest request) {
        PayrollIngestionRequest.Day day = request.day();
        boolean salary = request.vacancyType() == PayStructureType.SALARY;
        List<CreditType> kinds = new ArrayList<>();
        if (day.kind() == DayKind.PAID_DAY_OFF) {
            if (!salary) {
                throw new IllegalArgumentException("Only a Salary vacancy pays a day off");
            }
            kinds.add(CreditType.SALARY_DAY);
            return kinds;
        }
        // A worked day with no minute inside the shift (checked in after the shift ended) earns nothing for its time:
        // its share is 0 (plan §18 AJ-8), so it has no day or week-off credit and only its overtime can still be paid.
        // Two exceptions: Piece Rate is paid per approved unit, whenever they were made; and a Salary week-off is paid
        // whole whether or not the worker came (AI-3), so its Salary day stays.
        boolean pieceRate = request.vacancyType() == PayStructureType.PIECE_RATE;
        boolean timePaid = day.anyTimeInShift() || pieceRate;
        if (timePaid || (salary && day.weekOff())) {
            kinds.add(salary ? CreditType.SALARY_DAY : CreditType.DAY);
        }
        // Week-off Work only when it is payable now: while its decision waits, the day is sent again once it is
        // decided; a rejected one pays the hours only (AJ-14, AL-3).
        if (day.weekOff() && timePaid && day.weekOffWorkPayable()) {
            kinds.add(CreditType.WEEK_OFF_WORK);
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

    /** The credit type in words, for messages. */
    private static String label(CreditType type) {
        return switch (type) {
            case DAY -> "day";
            case SALARY_DAY -> "Salary day";
            case OVERTIME -> "overtime";
            case WEEK_OFF_WORK -> "week-off work";
            case FESTIVAL_WORK -> "festival work";
            case CORRECTION -> "correction";
        };
    }

    private void raiseCreditAnomalies(PayrollCredit credit, CreditDeductions.Applied applied) {
        if (applied.capped()) {
            anomalies.save(new PayrollAnomaly(credit.getWorkerId(), credit.getCompanyId(), credit.getId(),
                    PayrollAnomalyType.DEDUCTION_CAPPED, clock.instant(), "Requested deductions of "
                    + PayText.inr(applied.requested()) + " capped to " + PayText.inr(applied.applied()) + " by the "
                    + applied.wallText() + "."));
        }
        if (credit.getNetAmount().signum() < 0) {
            anomalies.save(new PayrollAnomaly(credit.getWorkerId(), credit.getCompanyId(), credit.getId(),
                    PayrollAnomalyType.NEGATIVE_NET, clock.instant(), "Net amount for this credit is negative: "
                    + PayText.inr(credit.getNetAmount())));
        }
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

    /** What the assignment's HELD credits of the payroll month already took on each capped row. */
    private Map<UUID, BigDecimal> heldInPayrollMonth(UUID assignmentId, YearMonth payrollMonth,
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
