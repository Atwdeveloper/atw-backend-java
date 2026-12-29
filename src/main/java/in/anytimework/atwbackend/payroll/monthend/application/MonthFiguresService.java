package in.anytimework.atwbackend.payroll.monthend.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository.WorkerDeductionTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository.MonthEndEarningTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.WorkerTotals;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.WorkerRateTotal;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.monthend.application.MonthRounding.DeductionInput;
import in.anytimework.atwbackend.payroll.monthend.application.MonthRounding.EarningInput;
import in.anytimework.atwbackend.payroll.monthend.application.MonthRounding.Input;
import in.anytimework.atwbackend.payroll.monthend.application.MonthRounding.StatutoryInput;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.DeductionRow;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.EarningRow;
import in.anytimework.atwbackend.payroll.monthend.application.WorkerMonthFigures.StatutoryRow;
import in.anytimework.atwbackend.payroll.monthend.domain.NetRounding;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonth;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthLine;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthLineRepository;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthRepository;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader.ComponentName;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader.RateDetail;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Each worker's month figures by rule P (step 2c, plan §18 AZ-10, AZ-13), in whichever state the company's month is:
 * worked out live from the payable credits while it isn't fully closed ({@link MonthFiguresStatus#PROVISIONAL}), read
 * back as frozen at "Close fully" ({@link MonthFiguresStatus#FINAL}), or none for a month fully closed before step 2c
 * ({@link MonthFiguresStatus#CLOSED_BEFORE_ROUNDING}: its reports keep their old code).
 *
 * <p>A company's month is worked out with five aggregate queries whatever the number of credits (per worker; per
 * worker and earnings row; per worker, statutory row and rate row; per worker and deduction; the versions used), then
 * one each for the component names and the rate rows. One worker's pay slip is worked out from the lines it already
 * loaded ({@link #forWorker}), with the same rows, so both give the same figures.</p>
 */
@Service
@Transactional(readOnly = true)
public class MonthFiguresService {

    private static final List<PayrollCreditStatus> PAYABLE = List.of(PayrollCreditStatus.PENDING,
            PayrollCreditStatus.RELEASED);

    /** Earnings rows in pay slip order: by section, the component's place, wallet before fund, then the id. */
    private static final Comparator<EarningSum> COMPONENT_ORDER = Comparator
            .comparingInt((EarningSum e) -> e.section().ordinal())
            .thenComparingInt(EarningSum::displayOrder)
            .thenComparingInt(e -> e.goesTo().ordinal())
            .thenComparing(e -> String.valueOf(e.payComponentId()));
    /** Adjustment rows: oldest work month first, then wallet before fund. */
    private static final Comparator<EarningSum> ADJUSTMENT_ORDER = Comparator
            .comparing(EarningSum::workMonth, Comparator.nullsFirst(Comparator.<YearMonth>naturalOrder()))
            .thenComparingInt(e -> e.goesTo().ordinal());

    private final PayrollMonthCloseRepository monthCloses;
    private final PayrollCreditRepository credits;
    private final PayrollCreditEarningRepository earningLines;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final PayrollCreditDeductionRepository deductionLines;
    private final PayComponentNameReader componentNames;
    private final StatutoryRateReader statutoryRates;
    private final PayrollSettingReader settings;
    private final PayrollWorkerMonthRepository workerMonths;
    private final PayrollWorkerMonthLineRepository workerMonthLines;

    public MonthFiguresService(PayrollMonthCloseRepository monthCloses, PayrollCreditRepository credits,
                               PayrollCreditEarningRepository earningLines,
                               PayrollCreditStatutoryRepository statutoryLines,
                               PayrollCreditDeductionRepository deductionLines, PayComponentNameReader componentNames,
                               StatutoryRateReader statutoryRates, PayrollSettingReader settings,
                               PayrollWorkerMonthRepository workerMonths,
                               PayrollWorkerMonthLineRepository workerMonthLines) {
        this.monthCloses = monthCloses;
        this.credits = credits;
        this.earningLines = earningLines;
        this.statutoryLines = statutoryLines;
        this.deductionLines = deductionLines;
        this.componentNames = componentNames;
        this.statutoryRates = statutoryRates;
        this.settings = settings;
        this.workerMonths = workerMonths;
        this.workerMonthLines = workerMonthLines;
    }

    /**
     * One company's month: its status and, unless it was fully closed before step 2c, every worker's figures (each
     * worker with payable credits paid in the month), by worker id.
     */
    public record CompanyMonthFigures(MonthFiguresStatus status, Map<UUID, WorkerMonthFigures> byWorker) {

        public CompanyMonthFigures {
            byWorker = Map.copyOf(byWorker);
        }
    }

    /** Where a company's month figures come from: see {@link MonthFiguresStatus}. */
    public MonthFiguresStatus status(UUID companyId, YearMonth month) {
        return statusOf(monthCloses.findByCompanyIdAndPeriodMonth(companyId, month.atDay(1)).orElse(null));
    }

    /** {@link #status} from an already read close row ({@code null} when the month has none). */
    public static MonthFiguresStatus statusOf(PayrollMonthClose close) {
        if (close == null || close.getState() != PayrollMonthCloseState.FULLY_CLOSED) {
            return MonthFiguresStatus.PROVISIONAL;
        }
        return close.isFiguresFrozen() ? MonthFiguresStatus.FINAL : MonthFiguresStatus.CLOSED_BEFORE_ROUNDING;
    }

    /** One company's month figures in its current state (see {@link CompanyMonthFigures}). */
    public CompanyMonthFigures forCompany(UUID companyId, YearMonth month) {
        MonthFiguresStatus status = status(companyId, month);
        return switch (status) {
            case PROVISIONAL -> new CompanyMonthFigures(status, workOut(companyId, month));
            case FINAL -> new CompanyMonthFigures(status, byWorker(frozen(
                    workerMonths.findByCompanyIdAndPayrollMonth(companyId, month.atDay(1)))));
            case CLOSED_BEFORE_ROUNDING -> new CompanyMonthFigures(status, Map.of());
        };
    }

    /**
     * Works out every worker's figures for one company's month from its payable credits (PENDING and RELEASED), by
     * rule P, whatever the month's state: the provisional figures, and what "Close fully" freezes. Each comes back
     * {@link MonthFiguresStatus#PROVISIONAL}.
     */
    public Map<UUID, WorkerMonthFigures> workOut(UUID companyId, YearMonth month) {
        LocalDate payrollMonth = month.atDay(1);
        List<WorkerTotals> totals = credits.sumByWorker(companyId, payrollMonth, PAYABLE);
        if (totals.isEmpty()) {
            return Map.of();
        }
        Map<UUID, BigDecimal> exactNet = new LinkedHashMap<>();
        for (WorkerTotals t : totals) {
            exactNet.put(t.getWorkerId(), t.getNet());
        }
        List<EarningSum> earnings = new ArrayList<>();
        for (MonthEndEarningTotal t : earningLines.sumPayableForMonthEnd(companyId, payrollMonth)) {
            earnings.add(new EarningSum(t.getWorkerId(), t.getPayComponentId(), t.getSection(), t.getGoesTo(),
                    t.getWorkMonth() == null ? null : YearMonth.from(t.getWorkMonth()), t.getAmount(), null, 0));
        }
        List<StatutorySum> statutory = new ArrayList<>();
        for (WorkerRateTotal t : statutoryLines.sumByWorkerAndRate(companyId, payrollMonth, PAYABLE)) {
            statutory.add(new StatutorySum(t.getWorkerId(), t.getStatutoryComponentId(), t.getStatutoryComponentRateId(),
                    t.getPaidBy(), t.getAmount(), t.getLastCreditDate()));
        }
        List<DeductionSum> deductions = new ArrayList<>();
        for (WorkerDeductionTotal t : deductionLines.sumPayableByWorkerAndDeduction(companyId, payrollMonth)) {
            deductions.add(new DeductionSum(t.getWorkerId(), t.getDeductionId(), t.getAmount(),
                    t.getFirstCreditDate()));
        }
        PayComponentNameReader.Names names = componentNames.read(credits.findPayStructureVersionIds(companyId,
                payrollMonth, PAYABLE));
        Map<UUID, Input> inputs = inputs(companyId, month, netRounding(month), exactNet, earnings, statutory,
                deductions, names);
        Map<UUID, WorkerMonthFigures> out = new LinkedHashMap<>();
        inputs.forEach((workerId, input) -> out.put(workerId, MonthRounding.round(input)));
        return out;
    }

    /**
     * One worker's month figures per company, for the pay slip (which covers every company), from the payable credits
     * and lines it already loaded: frozen for a company whose month "Close fully" froze ({@code FINAL}), worked out
     * from these lines for one not fully closed ({@code PROVISIONAL}) and, by the interim rule
     * ({@link MonthRounding#legacy}), for one fully closed before step 2c ({@code CLOSED_BEFORE_ROUNDING}). Ordered by
     * company id. Queries: the close row of each company; for the frozen ones, their rows and lines (2); for the others,
     * the versions used and their component names (2 per company) and the rate rows (1).
     *
     * @param payable            the worker's payable credits paid in the month (ROUNDING credits are left out here)
     * @param earnings           their earning lines
     * @param statutory          their statutory lines
     * @param deductionsByCredit their deduction lines, by credit id
     */
    public List<WorkerMonthFigures> forWorker(UUID workerId, YearMonth month, List<PayrollCredit> payable,
                                              List<PayrollCreditEarning> earnings,
                                              List<PayrollCreditStatutory> statutory,
                                              Map<UUID, List<DeductionAmount>> deductionsByCredit) {
        Map<UUID, PayrollCredit> creditById = new HashMap<>();
        Map<UUID, List<PayrollCredit>> byCompany = new TreeMap<>(Comparator.comparing(UUID::toString));
        for (PayrollCredit c : payable) {
            creditById.put(c.getId(), c);
            byCompany.computeIfAbsent(c.getCompanyId(), k -> new ArrayList<>()).add(c);
        }
        if (byCompany.isEmpty()) {
            return List.of();
        }
        Map<UUID, MonthFiguresStatus> statusByCompany = new HashMap<>();
        List<UUID> frozenCompanies = new ArrayList<>();
        for (UUID companyId : byCompany.keySet()) {
            MonthFiguresStatus status = status(companyId, month);
            statusByCompany.put(companyId, status);
            if (status == MonthFiguresStatus.FINAL) {
                frozenCompanies.add(companyId);
            }
        }
        Map<UUID, WorkerMonthFigures> frozenByCompany = new HashMap<>();
        if (!frozenCompanies.isEmpty()) {
            // One frozen month per company here (the same worker), so key them by company, never by worker.
            for (WorkerMonthFigures f : frozen(workerMonths.findByWorkerIdAndPayrollMonthAndCompanyIdIn(workerId,
                    month.atDay(1), frozenCompanies))) {
                frozenByCompany.put(f.companyId(), f);
            }
        }
        NetRounding netRounding = netRounding(month);
        List<WorkerMonthFigures> out = new ArrayList<>();
        for (Map.Entry<UUID, List<PayrollCredit>> entry : byCompany.entrySet()) {
            UUID companyId = entry.getKey();
            MonthFiguresStatus status = statusByCompany.get(companyId);
            WorkerMonthFigures frozen = frozenByCompany.get(companyId);
            if (status == MonthFiguresStatus.FINAL && frozen != null) {
                out.add(frozen);
                continue;
            }
            List<PayrollCredit> companyCredits = entry.getValue().stream().filter(c -> !c.isRounding()).toList();
            if (companyCredits.isEmpty()) {
                continue;
            }
            Input input = inputFromLines(workerId, companyId, month, netRounding, companyCredits, creditById, earnings,
                    statutory, deductionsByCredit);
            out.add(status == MonthFiguresStatus.CLOSED_BEFORE_ROUNDING ? MonthRounding.legacy(input)
                    : MonthRounding.round(input));
        }
        return out;
    }

    /**
     * The Payroll Setting "Month-end net rounding" in force on the month's last day (it changes only from a month's
     * 1st, so this is the whole month's value). Up to the rupee, the starting value (AZ-4), for a month before the
     * setting's first value.
     */
    public NetRounding netRounding(YearMonth month) {
        return settings.choice(PayrollSettingKey.MONTH_END_NET_ROUNDING, month.atEndOfMonth())
                .map(NetRounding::fromToken)
                .orElse(NetRounding.UP_TO_RUPEE);
    }

    // ================================================================================================== inputs

    /** The pay slip's rows for one company, from the loaded lines, shaped like the aggregate queries' rows. */
    private Input inputFromLines(UUID workerId, UUID companyId, YearMonth month, NetRounding netRounding,
                                 List<PayrollCredit> companyCredits, Map<UUID, PayrollCredit> creditById,
                                 List<PayrollCreditEarning> earnings, List<PayrollCreditStatutory> statutory,
                                 Map<UUID, List<DeductionAmount>> deductionsByCredit) {
        Set<UUID> ids = companyCredits.stream().map(PayrollCredit::getId).collect(Collectors.toSet());
        BigDecimal exactNet = companyCredits.stream().map(PayrollCredit::getNetAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<EarningSum> earningSums = new ArrayList<>();
        for (PayrollCreditEarning line : earnings) {
            if (!ids.contains(line.getPayrollCreditId())) {
                continue;
            }
            YearMonth workMonth = line.getPayComponentId() == null
                    ? YearMonth.from(creditById.get(line.getPayrollCreditId()).getCreditDate()) : null;
            earningSums.add(new EarningSum(workerId, line.getPayComponentId(), line.getSection(), line.getGoesTo(),
                    workMonth, line.getAmount(), null, 0));
        }
        List<StatutorySum> statutorySums = new ArrayList<>();
        for (PayrollCreditStatutory line : statutory) {
            if (!ids.contains(line.getPayrollCreditId())) {
                continue;
            }
            statutorySums.add(new StatutorySum(workerId, line.getStatutoryComponentId(),
                    line.getStatutoryComponentRateId(), line.getPaidBy(), line.getAmount(),
                    creditById.get(line.getPayrollCreditId()).getCreditDate()));
        }
        List<DeductionSum> deductionSums = new ArrayList<>();
        for (PayrollCredit c : companyCredits) {
            for (DeductionAmount d : deductionsByCredit.getOrDefault(c.getId(), List.of())) {
                deductionSums.add(new DeductionSum(workerId, d.deductionId(), d.amount(), c.getCreditDate()));
            }
        }
        PayComponentNameReader.Names names = componentNames.read(credits.findPayStructureVersionIds(companyId,
                month.atDay(1), PAYABLE));
        Map<UUID, BigDecimal> net = Map.of(workerId, exactNet);
        return inputs(companyId, month, netRounding, net, earningSums, statutorySums, deductionSums, names)
                .get(workerId);
    }

    /**
     * Folds the summed lines into each worker's rows, in display order: the earnings rows by (component, destination)
     * and the adjustment's by (work month, destination); the statutory rows by (statutory row, payer), each with the
     * rule of the rate row its latest credit used (one batched read of the rate rows); the deductions by the first
     * work date each was taken on. Every worker in {@code exactNet} gets an input.
     */
    private Map<UUID, Input> inputs(UUID companyId, YearMonth month, NetRounding netRounding,
                                    Map<UUID, BigDecimal> exactNet, List<EarningSum> earnings,
                                    List<StatutorySum> statutory, List<DeductionSum> deductions,
                                    PayComponentNameReader.Names names) {
        Map<UUID, Map<EarningKey, EarningSum>> earningsByWorker = new HashMap<>();
        for (EarningSum e : earnings) {
            EarningKey key = new EarningKey(e.payComponentId(), e.goesTo(), e.payComponentId() == null ? e.workMonth()
                    : null);
            Optional<ComponentName> name = e.payComponentId() == null ? Optional.empty()
                    : names.newest(e.payComponentId());
            EarningSum named = new EarningSum(e.workerId(), e.payComponentId(), e.section(), e.goesTo(), key.workMonth(),
                    e.amount(), name.map(ComponentName::kind).orElse(null),
                    name.map(ComponentName::displayOrder).orElse(Integer.MAX_VALUE));
            earningsByWorker.computeIfAbsent(e.workerId(), k -> new LinkedHashMap<>()).merge(key, named,
                    EarningSum::plus);
        }

        Map<UUID, RateDetail> rates = statutoryRates.details(statutory.stream().map(StatutorySum::rateId).distinct()
                .toList());
        Map<UUID, Map<StatutoryKey, StatutorySum>> statutoryByWorker = new HashMap<>();
        for (StatutorySum s : statutory) {
            statutoryByWorker.computeIfAbsent(s.workerId(), k -> new LinkedHashMap<>())
                    .merge(new StatutoryKey(s.statutoryComponentId(), s.paidBy()), s, StatutorySum::plus);
        }

        Map<UUID, Map<UUID, DeductionSum>> deductionsByWorker = new HashMap<>();
        for (DeductionSum d : deductions) {
            deductionsByWorker.computeIfAbsent(d.workerId(), k -> new LinkedHashMap<>())
                    .merge(d.deductionId(), d, DeductionSum::plus);
        }

        Map<UUID, Input> out = new LinkedHashMap<>();
        for (Map.Entry<UUID, BigDecimal> entry : exactNet.entrySet()) {
            UUID workerId = entry.getKey();
            Collection<EarningSum> rows = earningsByWorker.getOrDefault(workerId, Map.of()).values();
            List<EarningInput> earningInputs = new ArrayList<>();
            rows.stream().filter(e -> e.payComponentId() != null).sorted(COMPONENT_ORDER)
                    .forEach(e -> earningInputs.add(e.toInput()));
            rows.stream().filter(e -> e.payComponentId() == null).sorted(ADJUSTMENT_ORDER)
                    .forEach(e -> earningInputs.add(e.toInput()));

            List<StatutoryInput> statutoryInputs = statutoryByWorker.getOrDefault(workerId, Map.of()).values().stream()
                    .sorted(Comparator.comparing((StatutorySum s) -> categoryCode(rates, s.rateId()),
                                    Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparingInt(s -> s.paidBy() == PaidBy.WORKER ? 0 : 1)
                            .thenComparing(s -> rateName(rates, s.rateId()),
                                    Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(s -> s.statutoryComponentId().toString()))
                    .map(s -> new StatutoryInput(s.statutoryComponentId(), s.paidBy(), s.rateId(),
                            rates.get(s.rateId()) == null ? null : rates.get(s.rateId()).rounding(), s.amount()))
                    .toList();

            List<DeductionInput> deductionInputs = deductionsByWorker.getOrDefault(workerId, Map.of()).values()
                    .stream()
                    .sorted(Comparator.comparing(DeductionSum::firstCreditDate,
                                    Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(d -> d.deductionId().toString()))
                    .map(d -> new DeductionInput(d.deductionId(), d.amount()))
                    .toList();

            out.put(workerId, new Input(workerId, companyId, month, netRounding, earningInputs, statutoryInputs,
                    deductionInputs, entry.getValue()));
        }
        return out;
    }

    private static String categoryCode(Map<UUID, RateDetail> rates, UUID rateId) {
        RateDetail rate = rates.get(rateId);
        return rate == null ? null : rate.categoryCode();
    }

    private static String rateName(Map<UUID, RateDetail> rates, UUID rateId) {
        RateDetail rate = rates.get(rateId);
        return rate == null ? null : rate.name();
    }

    // ================================================================================================== frozen

    /**
     * Frozen months with their rows (one query for the rows), each {@link MonthFiguresStatus#FINAL}, in the order given.
     * A list, not a map: the caller keys it by what is unique in its own query (a company's months by worker, one
     * worker's months by company).
     */
    private List<WorkerMonthFigures> frozen(List<PayrollWorkerMonth> months) {
        if (months.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<PayrollWorkerMonthLine>> linesByMonth = new HashMap<>();
        for (PayrollWorkerMonthLine line : workerMonthLines.findByPayrollWorkerMonthIdInOrderByDisplayOrderAsc(
                months.stream().map(PayrollWorkerMonth::getId).toList())) {
            linesByMonth.computeIfAbsent(line.getPayrollWorkerMonthId(), k -> new ArrayList<>()).add(line);
        }
        List<WorkerMonthFigures> out = new ArrayList<>();
        for (PayrollWorkerMonth m : months) {
            List<EarningRow> earnings = new ArrayList<>();
            List<StatutoryRow> statutory = new ArrayList<>();
            List<DeductionRow> deductions = new ArrayList<>();
            for (PayrollWorkerMonthLine line : linesByMonth.getOrDefault(m.getId(), List.of())) {
                switch (line.getLineType()) {
                    case EARNING -> earnings.add(new EarningRow(line.getPayComponentId(), line.getWorkYearMonth(),
                            line.getSection(), line.getGoesTo(), line.getExactAmount(), line.getAmount(),
                            line.isTakesLeftover()));
                    case STATUTORY -> statutory.add(new StatutoryRow(line.getStatutoryComponentId(), line.getPaidBy(),
                            line.getStatutoryComponentRateId(), line.getRounding(), line.getExactAmount(),
                            line.getAmount()));
                    case DEDUCTION -> deductions.add(new DeductionRow(line.getWorkerDeductionId(),
                            line.getExactAmount(), line.getAmount()));
                }
            }
            out.add(new WorkerMonthFigures(m.getWorkerId(), m.getCompanyId(), m.getPayrollYearMonth(),
                    MonthFiguresStatus.FINAL, m.getNetRounding(), earnings, statutory, deductions, m.getGross(),
                    m.getWorkerStatutory(), m.getCompanyStatutory(), m.getFundTotal(), m.getDeductions(),
                    m.getNetBeforeRounding(), m.getRoundOff(), m.getNet(), m.getExactNet(), m.getRoundingAmount()));
        }
        return out;
    }

    /** One company's frozen months by worker: the unique key (worker, company, month) makes each worker appear once. */
    private static Map<UUID, WorkerMonthFigures> byWorker(List<WorkerMonthFigures> figures) {
        Map<UUID, WorkerMonthFigures> out = new LinkedHashMap<>();
        for (WorkerMonthFigures f : figures) {
            out.put(f.workerId(), f);
        }
        return out;
    }

    // ================================================================================================== sums

    /** An earnings row group: a component and destination, or the adjustment of one work month and destination. */
    private record EarningKey(UUID payComponentId, PayDestination goesTo, YearMonth workMonth) {
    }

    /** One summed earnings row, with the component's kind and place once named. */
    private record EarningSum(UUID workerId, UUID payComponentId, PaySection section, PayDestination goesTo,
                              YearMonth workMonth, BigDecimal amount,
                              ComponentKind kind,
                              int displayOrder) {

        EarningSum plus(EarningSum other) {
            return new EarningSum(workerId, payComponentId, section, goesTo, workMonth, amount.add(other.amount), kind,
                    displayOrder);
        }

        EarningInput toInput() {
            return new EarningInput(payComponentId, workMonth, section, goesTo, kind, displayOrder, amount);
        }
    }

    private record StatutoryKey(UUID statutoryComponentId, PaidBy paidBy) {
    }

    /**
     * One summed statutory row of one rate row; merged per (statutory row, payer), keeping the rate row used on the
     * latest date (ties: the larger rate id, so the answer never depends on the order the rows come in).
     */
    private record StatutorySum(UUID workerId, UUID statutoryComponentId, UUID rateId, PaidBy paidBy,
                                BigDecimal amount, LocalDate lastCreditDate) {

        StatutorySum plus(StatutorySum other) {
            boolean otherIsNewer = newer(other.lastCreditDate, other.rateId, lastCreditDate, rateId);
            return new StatutorySum(workerId, statutoryComponentId, otherIsNewer ? other.rateId : rateId, paidBy,
                    amount.add(other.amount), otherIsNewer ? other.lastCreditDate : lastCreditDate);
        }

        private static boolean newer(LocalDate date, UUID rate, LocalDate thanDate, UUID thanRate) {
            if (date == null || thanDate == null) {
                return thanDate == null && date != null;
            }
            int byDate = date.compareTo(thanDate);
            return byDate != 0 ? byDate > 0 : rate.toString().compareTo(thanRate.toString()) > 0;
        }
    }

    /** One worker deduction's summed lines, with the first work date it was taken on. */
    private record DeductionSum(UUID workerId, UUID deductionId, BigDecimal amount, LocalDate firstCreditDate) {

        DeductionSum plus(DeductionSum other) {
            LocalDate first = firstCreditDate == null ? other.firstCreditDate
                    : other.firstCreditDate == null || firstCreditDate.isBefore(other.firstCreditDate) ? firstCreditDate
                    : other.firstCreditDate;
            return new DeductionSum(workerId, deductionId, amount.add(other.amount), first);
        }
    }
}
