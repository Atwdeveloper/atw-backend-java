package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAssignmentLookup;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAssignmentLookup.DeductionAssignment;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.MinWageRow;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The minimum-wage report (payroll redesign step 2g, plan §18 BA; spec §8: "Admin and RM see a list of worker-days below
 * minimum wage by company, so RMs can push rates up"): for one payroll month, one row per company and vacancy whose
 * pay fell below the minimum wage. The days the engine topped up (every type but Piece Rate) and the Piece Rate days
 * that stayed below the minimum (the top-up switch is Off). Read live from the credits, nothing stored (the credits
 * already carry the top-up and the flag).
 *
 * <p>Simple by the owner's choice (30 Dec 2026): no worklist entries, no email to the company and no Piece Rate
 * shortfall amount yet. A new minimum wage reaches only the vacancies whose rate is below it: a new vacancy can't be
 * published below it, and a running one keeps its rate with the top-up paid on top, which this report lists.</p>
 *
 * <p>Batched: one query for the month's rows, one for their assignments, one for the company names. Permissions are
 * checked by the controller ({@code payroll.view_reports}).</p>
 */
@Service
@Transactional(readOnly = true)
public class MinWageReportService {

    static final String UNKNOWN_COMPANY = "Unknown company";
    static final String UNKNOWN_VACANCY = "Unknown vacancy";

    private final PayrollCreditRepository credits;
    private final DeductionAssignmentLookup assignments;
    private final CompanyLookupService companyLookup;

    public MinWageReportService(PayrollCreditRepository credits, DeductionAssignmentLookup assignments,
                                CompanyLookupService companyLookup) {
        this.credits = credits;
        this.assignments = assignments;
        this.companyLookup = companyLookup;
    }

    /**
     * The month's rows, by company name then vacancy code.
     *
     * @param month     the payroll month (the month the credits are paid in)
     * @param companyId one company only; {@code null} for every company
     * @throws ResourceNotFoundException when {@code companyId} names no company (404)
     */
    public List<MinWageReportRowView> report(YearMonth month, UUID companyId) {
        Objects.requireNonNull(month, "month");
        if (companyId != null && !companyLookup.exists(companyId)) {
            throw new ResourceNotFoundException("Company not found");
        }
        List<MinWageRow> rows = companyId == null
                ? credits.findMinWageRows(month.atDay(1))
                : credits.findMinWageRowsOfCompany(month.atDay(1), companyId);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, DeductionAssignment> byAssignment = assignments.find(
                rows.stream().map(MinWageRow::getVacancyApplicationId).distinct().toList());

        Map<Key, Totals> byVacancy = new LinkedHashMap<>();
        for (MinWageRow row : rows) {
            DeductionAssignment assignment = byAssignment.get(row.getVacancyApplicationId());
            // An assignment that can't be found keeps a row of its own, so its money is never hidden.
            UUID groupId = assignment != null ? assignment.vacancyId() : row.getVacancyApplicationId();
            Totals totals = byVacancy.computeIfAbsent(new Key(row.getCompanyId(), groupId),
                    k -> new Totals(assignment, row.getVacancyType()));
            totals.add(row);
        }
        Map<UUID, String> companyNames = companyNames(byVacancy.keySet().stream().map(Key::companyId).toList());

        List<MinWageReportRowView> result = new ArrayList<>(byVacancy.size());
        byVacancy.forEach((key, t) -> result.add(new MinWageReportRowView(key.companyId(),
                companyNames.getOrDefault(key.companyId(), UNKNOWN_COMPANY),
                t.assignment != null ? t.assignment.vacancyId() : null,
                t.assignment != null ? t.assignment.vacancyCode() : UNKNOWN_VACANCY, t.vacancyType,
                t.workers.size(), t.toppedUpDays, t.topUpTotal.setScale(2, RoundingMode.HALF_UP),
                t.belowMinimumDays)));
        result.sort(Comparator.comparing(MinWageReportRowView::companyName)
                .thenComparing(MinWageReportRowView::companyId)
                .thenComparing(MinWageReportRowView::vacancyCode));
        return result;
    }

    /**
     * Company names in one batch. {@link CompanyLookupService#getExisting} leaves out an id it can't find instead of
     * throwing, so a missing company never fails this read-only transaction.
     */
    private Map<UUID, String> companyNames(List<UUID> companyIds) {
        Map<UUID, CompanySummary> existing = companyLookup.getExisting(companyIds.stream().distinct().toList());
        Map<UUID, String> names = new LinkedHashMap<>();
        existing.forEach((id, company) -> names.put(id, company.name()));
        return names;
    }

    private record Key(UUID companyId, UUID groupId) {
    }

    /** One vacancy's running totals. */
    private static final class Totals {
        private final DeductionAssignment assignment;
        private final String vacancyType;
        private final Set<UUID> workers = new HashSet<>();
        private long toppedUpDays;
        private BigDecimal topUpTotal = BigDecimal.ZERO;
        private long belowMinimumDays;

        private Totals(DeductionAssignment assignment, String vacancyType) {
            this.assignment = assignment;
            this.vacancyType = vacancyType;
        }

        private void add(MinWageRow row) {
            workers.add(row.getWorkerId());
            toppedUpDays += row.getToppedUpDays();
            topUpTotal = topUpTotal.add(row.getTopUpTotal());
            belowMinimumDays += row.getBelowMinimumDays();
        }
    }
}
