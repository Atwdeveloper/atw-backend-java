package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader.ComponentName;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader.RateDetail;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The admin reads of payroll credits (design §5.6, §20.4): the paginated list and the single-credit detail. Credits are
 * written only by the credit writer ({@link PayrollCreditService}) and advanced only by the trial's release or forfeit,
 * the month's release and the release at the worker's exit (plan §18 AJ-19 to AJ-21); this class never changes
 * anything. Permissions are checked by the controller ({@code payroll.view_credits}).
 *
 * <p>Flow of the detail: {@code AdminPayrollCreditController.get} → {@link #get} → the credit row, then one query per
 * line table (earning, statutory, deduction lines), one for the component names of the credit's Pay Structure version
 * and one per statutory table for the rate rows used → {@link PayrollCreditDetailView}.</p>
 */
@Service
@Transactional(readOnly = true)
public class PayrollCreditQueryService {

    /** The columns the list can be sorted by: real scalar columns of {@code payroll_credit}. */
    static final Set<String> ALLOWED_SORT = Set.of("netAmount", "creditDate", "payrollMonth", "creditType", "status",
            "createdAt");

    /** Statutory lines: by category, the worker's own share first, then by name. */
    private static final Comparator<PayrollCreditDetailView.StatutoryLine> STATUTORY_ORDER = Comparator
            .comparing(PayrollCreditDetailView.StatutoryLine::categoryCode, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(l -> l.paidBy() == PaidBy.WORKER ? 0 : 1)
            .thenComparing(PayrollCreditDetailView.StatutoryLine::name, Comparator.nullsLast(Comparator.naturalOrder()));

    private final PayrollCreditRepository credits;
    private final PayrollCreditEarningRepository earnings;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final PayComponentNameReader componentNames;
    private final StatutoryRateReader statutoryRates;
    private final DeductionBreakdownResolver deductionBreakdown;
    private final ObjectMapper objectMapper;

    public PayrollCreditQueryService(PayrollCreditRepository credits, PayrollCreditEarningRepository earnings,
                                     PayrollCreditStatutoryRepository statutoryLines,
                                     PayComponentNameReader componentNames, StatutoryRateReader statutoryRates,
                                     DeductionBreakdownResolver deductionBreakdown, ObjectMapper objectMapper) {
        this.credits = credits;
        this.earnings = earnings;
        this.statutoryLines = statutoryLines;
        this.componentNames = componentNames;
        this.statutoryRates = statutoryRates;
        this.deductionBreakdown = deductionBreakdown;
        this.objectMapper = objectMapper;
    }

    /**
     * One credit with its versions, lines, deductions and snapshot.
     *
     * @throws ResourceNotFoundException when no credit has this id
     */
    public PayrollCreditDetailView get(UUID id) {
        PayrollCredit credit = credits.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payroll credit not found"));
        List<UUID> ids = List.of(id);
        UUID versionId = credit.getPayStructureVersionId();
        PayComponentNameReader.Names names = componentNames.read(List.of(versionId));

        List<PayrollCreditEarning> earningRows = new ArrayList<>(earnings.findByPayrollCreditIdIn(ids));
        earningRows.sort(Comparator
                .comparing((PayrollCreditEarning l) -> l.getSection().ordinal())
                .thenComparingInt(l -> names.of(versionId, l.getPayComponentId())
                        .map(ComponentName::displayOrder).orElse(Integer.MAX_VALUE))
                .thenComparing(PayrollCreditEarning::isExtraPayPart)
                .thenComparing(l -> l.getLineKind().ordinal()));
        List<PayrollCreditDetailView.EarningLine> earningLines = earningRows.stream()
                .map(l -> earningLine(l, names.of(versionId, l.getPayComponentId())))
                .toList();

        List<PayrollCreditStatutory> statutoryRows = statutoryLines.findByPayrollCreditIdIn(ids);
        Map<UUID, RateDetail> rates = statutoryRates.details(statutoryRows.stream()
                .map(PayrollCreditStatutory::getStatutoryComponentRateId).distinct().toList());
        List<PayrollCreditDetailView.StatutoryLine> statutory = statutoryRows.stream()
                .map(l -> statutoryLine(l, rates.get(l.getStatutoryComponentRateId())))
                .sorted(STATUTORY_ORDER)
                .toList();

        PayrollCreditDetailView.Versions versions = new PayrollCreditDetailView.Versions(
                credit.getVacancyPayStructureId(), versionId, names.versionNo(versionId).orElse(null),
                credit.getMinimumWageRateId());
        return new PayrollCreditDetailView(PayrollCreditView.from(credit), versions, earningLines, statutory,
                deductionBreakdown.resolveForCredit(id), objectMapper.readTree(credit.getSettingsSnapshot()));
    }

    /**
     * The admin list: paginated, filterable, sortable (only by {@link #ALLOWED_SORT}). The table grows by several rows
     * per worker per day, so it is never read whole. Each row is the credit's header only (no line queries). The
     * credit-date bounds filter the work date and {@code payrollMonth} the month the credit is paid in (plan §18 AJ-17,
     * AL-9); the two can be combined.
     *
     * @throws in.anytimework.atwbackend.shared.exception.ValidationException when sorted by a column not allowed
     */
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
        if (criteria.trial() != null) {
            predicates.add(PayrollCreditSpecifications.isTrial(criteria.trial()));
        }
        if (criteria.creditDateFrom() != null && criteria.creditDateTo() != null) {
            predicates.add(PayrollCreditSpecifications.creditDateBetween(criteria.creditDateFrom(),
                    criteria.creditDateTo()));
        } else if (criteria.creditDateFrom() != null) {
            predicates.add(PayrollCreditSpecifications.creditDateOnOrAfter(criteria.creditDateFrom()));
        } else if (criteria.creditDateTo() != null) {
            predicates.add(PayrollCreditSpecifications.creditDateOnOrBefore(criteria.creditDateTo()));
        }
        if (criteria.payrollMonth() != null) {
            predicates.add(PayrollCreditSpecifications.hasPayrollMonth(criteria.payrollMonth().atDay(1)));
        }
        Page<PayrollCredit> page = credits.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PayrollCreditView::from));
    }

    private static PayrollCreditDetailView.EarningLine earningLine(PayrollCreditEarning line,
                                                                   Optional<ComponentName> name) {
        return new PayrollCreditDetailView.EarningLine(line.getPayComponentId(),
                name.map(ComponentName::name).orElse(null), name.map(ComponentName::payslipLabel).orElse(null),
                name.map(ComponentName::kind).orElse(null), line.getSection(), line.getLineKind(),
                line.isInsidePayRate(), line.isExtraPayPart(), line.getGoesTo(), line.getAmount());
    }

    private static PayrollCreditDetailView.StatutoryLine statutoryLine(PayrollCreditStatutory line, RateDetail rate) {
        return new PayrollCreditDetailView.StatutoryLine(line.getStatutoryComponentId(),
                line.getStatutoryComponentRateId(), rate == null ? null : rate.categoryCode(),
                rate == null ? null : rate.name(), line.getPaidBy(), rate == null ? null : rate.reportField(),
                rate == null ? null : rate.ratePercent(), line.getBaseAmount(), line.getAmount(), line.getNote());
    }
}
