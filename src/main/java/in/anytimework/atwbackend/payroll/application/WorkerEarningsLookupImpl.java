package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.WorkerEarningsRepository;
import in.anytimework.atwbackend.payroll.credit.domain.WorkerEarningsRepository.EarningRow;
import in.anytimework.atwbackend.payroll.credit.domain.WorkerEarningsRepository.MonthNet;
import in.anytimework.atwbackend.payroll.credit.domain.WorkerEarningsRepository.WorkerMonthReleased;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The wallet's read of one worker's pay ({@link WorkerEarningsLookup}, wallet build D2). It sits next to
 * {@link PayrollReportService} so the totals round each month with the pay slip's own method
 * ({@link PayrollReportService#roundUpAtMonthEnd}), never a copy of it: a pay slip and the wallet can't disagree.
 *
 * <p>The Earnings page has its own lean query ({@link WorkerEarningsRepository#findEarnings}) instead of the admin
 * credit list ({@code PayrollCreditQueryService.list}): that one returns a {@code PageResponse}, not a Spring Data
 * page, can't order by id (so its order isn't total), refuses sorts it doesn't allow, and loads whole credits with
 * their settings snapshots.</p>
 */
@Service
@Transactional(readOnly = true)
class WorkerEarningsLookupImpl implements WorkerEarningsLookup {

    /** What the wallet sees of a worker's credits: every status but FORFEITED. */
    private static final Set<String> SHOWN_STATUSES = Set.of(PayrollCreditStatus.HELD.name(),
            PayrollCreditStatus.PENDING.name(), PayrollCreditStatus.RELEASED.name());
    private static final BigDecimal ZERO_MONEY = new BigDecimal("0.00");
    private static final String UNKNOWN_COMPANY = "Unknown company";
    /** The most worker ids one IN list carries ({@link #released}). */
    static final int IN_LIST_CHUNK = 1000;

    private final WorkerEarningsRepository workerCredits;
    private final CompanyLookupService companyLookup;

    WorkerEarningsLookupImpl(WorkerEarningsRepository workerCredits, CompanyLookupService companyLookup) {
        this.workerCredits = workerCredits;
        this.companyLookup = companyLookup;
    }

    @Override
    public Totals totals(UUID workerId) {
        Objects.requireNonNull(workerId, "workerId");
        BigDecimal released = ZERO_MONEY;
        BigDecimal pending = ZERO_MONEY;
        BigDecimal held = ZERO_MONEY;
        // Each payroll month is rounded on its own, as its pay slip rounds it; then the months are added.
        for (MonthNet month : workerCredits.sumNetByPayrollMonth(workerId)) {
            released = released.add(PayrollReportService.roundUpAtMonthEnd(month.getReleased()));
            pending = pending.add(PayrollReportService.roundUpAtMonthEnd(month.getPending()));
            held = held.add(PayrollReportService.roundUpAtMonthEnd(month.getHeld()));
        }
        return new Totals(released, pending, held);
    }

    @Override
    public ReleasedChange releasedWithChange(UUID workerId, Map<YearMonth, BigDecimal> releasedNetChangeByMonth) {
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(releasedNetChangeByMonth, "releasedNetChangeByMonth");
        Map<YearMonth, BigDecimal> releasedByMonth = new HashMap<>();
        for (MonthNet month : workerCredits.sumNetByPayrollMonth(workerId)) {
            releasedByMonth.put(YearMonth.from(month.getPayrollMonth()), month.getReleased());
        }
        BigDecimal before = ZERO_MONEY;
        for (BigDecimal monthNet : releasedByMonth.values()) {
            before = before.add(PayrollReportService.roundUpAtMonthEnd(monthNet));
        }
        // Only the months that change can round differently: each moves from its old rounded figure to its new one.
        BigDecimal after = before;
        for (Map.Entry<YearMonth, BigDecimal> change : releasedNetChangeByMonth.entrySet()) {
            BigDecimal old = releasedByMonth.getOrDefault(Objects.requireNonNull(change.getKey(), "month"),
                    BigDecimal.ZERO);
            BigDecimal changed = old.add(Objects.requireNonNull(change.getValue(), "change"));
            after = after.subtract(PayrollReportService.roundUpAtMonthEnd(old))
                    .add(PayrollReportService.roundUpAtMonthEnd(changed));
        }
        return new ReleasedChange(before, after);
    }

    @Override
    public Map<UUID, BigDecimal> released(Collection<UUID> workerIds) {
        Objects.requireNonNull(workerIds, "workerIds");
        List<UUID> ids = workerIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<UUID, BigDecimal> result = new HashMap<>();
        ids.forEach(id -> result.put(id, ZERO_MONEY));
        for (int from = 0; from < ids.size(); from += IN_LIST_CHUNK) {
            List<UUID> chunk = ids.subList(from, Math.min(from + IN_LIST_CHUNK, ids.size()));
            for (WorkerMonthReleased month : workerCredits.sumReleasedByWorkerAndMonth(chunk)) {
                result.merge(month.getWorkerId(), PayrollReportService.roundUpAtMonthEnd(month.getReleased()),
                        BigDecimal::add);
            }
        }
        return result;
    }

    @Override
    public Page<EarningLine> earnings(UUID workerId, YearMonth payrollMonth, Set<String> statuses, Pageable pageable) {
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(pageable, "pageable");
        Set<String> wanted = statusesToShow(statuses);
        // The query fixes the order, so the caller's sort is dropped.
        Pageable unsorted = pageable.isPaged() ? PageRequest.of(pageable.getPageNumber(), pageable.getPageSize())
                : Pageable.unpaged();
        Page<EarningRow> page = workerCredits.findEarnings(workerId, wanted,
                payrollMonth != null ? payrollMonth.atDay(1) : null, unsorted);
        Map<UUID, String> companyNames = resolveCompanyNames(
                page.getContent().stream().map(EarningRow::getCompanyId).toList());
        return page.map(row -> new EarningLine(row.getCreditId(), row.getCreditDate(),
                YearMonth.from(row.getPayrollMonth()), row.getCompanyId(),
                companyNames.getOrDefault(row.getCompanyId(), UNKNOWN_COMPANY), row.getCreditType(), row.getStatus(),
                row.getNetAmount(), row.getReleasedAt(), row.getReleaseKind(), Boolean.TRUE.equals(row.getTrial())));
    }

    /**
     * Null or empty means all three. Anything else is a programming error: the wallet checks a client's values before
     * it calls, and FORFEITED is never shown.
     */
    private static Set<String> statusesToShow(Set<String> statuses) {
        if (statuses == null || statuses.isEmpty()) {
            return SHOWN_STATUSES;
        }
        for (String status : statuses) {
            if (status == null || !SHOWN_STATUSES.contains(status)) {
                throw new IllegalArgumentException("The Earnings page lists only HELD, PENDING and RELEASED credits, "
                        + "not " + status + ".");
            }
        }
        return statuses;
    }

    /**
     * Company names in one batch, as {@code PayrollReportService.resolveCompanyNames} reads them:
     * {@link CompanyLookupService#getExisting} leaves out a company it can't find instead of throwing (a lookup that
     * throws would mark the caller's transaction rollback-only), and such a company is shown as "Unknown company".
     */
    private Map<UUID, String> resolveCompanyNames(List<UUID> companyIds) {
        List<UUID> distinctIds = companyIds.stream().distinct().toList();
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, CompanySummary> existing = companyLookup.getExisting(distinctIds);
        Map<UUID, String> result = new HashMap<>();
        for (UUID companyId : distinctIds) {
            CompanySummary company = existing.get(companyId);
            result.put(companyId, company != null ? company.name() : UNKNOWN_COMPANY);
        }
        return result;
    }
}
