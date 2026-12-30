package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.credit.domain.CorrectionSource;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrection;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.CorrectionRow;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The admin reads of payroll credits (design §5.6, §20.4): the paginated list, the single-credit detail and the
 * corrections list (plan §18 AS-65). Credits are written only by the credit writer ({@link PayrollCreditService}) and
 * the correction writer, and advanced only by the trial's release or forfeit, the month's release and the release at
 * the worker's exit (plan §18 AJ-19 to AJ-21); this class never changes anything. Permissions are checked by the
 * controllers ({@code payroll.view_credits} for all three reads).
 *
 * <p>Flow of the detail: {@code AdminPayrollCreditController.get} → {@link #get} → the credit row, then one query per
 * line table (earning, statutory, deduction lines), one for the component names of the credit's Pay Structure version
 * and one per statutory table for the rate rows used, then the correction chain (at most three more queries) →
 * {@link PayrollCreditDetailView}. A month-end adjustment's block (step 2b) is read from its snapshot: no query.</p>
 *
 * <p>Flow of the corrections list: {@code AdminPayrollCorrectionController.list} → {@link #listCorrections} → one
 * grouped native query with its count query, then one batched admin-name lookup for the page →
 * {@link PayrollCorrectionRowView}.</p>
 */
@Service
@Transactional(readOnly = true)
public class PayrollCreditQueryService {

    private static final Logger log = LoggerFactory.getLogger(PayrollCreditQueryService.class);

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
    private final PayrollCorrectionRepository corrections;
    private final AdminActorLookupService adminActors;

    public PayrollCreditQueryService(PayrollCreditRepository credits, PayrollCreditEarningRepository earnings,
                                     PayrollCreditStatutoryRepository statutoryLines,
                                     PayComponentNameReader componentNames, StatutoryRateReader statutoryRates,
                                     DeductionBreakdownResolver deductionBreakdown, ObjectMapper objectMapper,
                                     PayrollCorrectionRepository corrections, AdminActorLookupService adminActors) {
        this.credits = credits;
        this.earnings = earnings;
        this.statutoryLines = statutoryLines;
        this.componentNames = componentNames;
        this.statutoryRates = statutoryRates;
        this.deductionBreakdown = deductionBreakdown;
        this.objectMapper = objectMapper;
        this.corrections = corrections;
        this.adminActors = adminActors;
    }

    /**
     * One credit with its correction chain, versions, lines, deductions and snapshot (plan §18 AS-65: the chain goes on
     * this existing detail and keeps its permission), and for a month-end adjustment how its amount was worked out
     * (step 2b).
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
        Chain chain = chainOf(credit);
        return new PayrollCreditDetailView(PayrollCreditView.from(credit), credit.getPayrollCorrectionId(),
                PayrollCreditView.isToRecover(credit, () -> monthSalaryFirstReleasedAt(credit)), chain.correction(),
                chain.original(), chain.corrections(),
                versions, earningLines, statutory, deductionBreakdown.resolveForCredit(id),
                monthEndAdjustment(credit), objectMapper.readTree(credit.getSettingsSnapshot()));
    }

    /**
     * A month-end adjustment's block (step 2b): how its amount was worked out, read from its snapshot
     * ({@link MonthEndAdjustmentSnapshot#fromJson}); empty for every other credit. A snapshot that can't be read as one
     * leaves the block empty and is logged, rather than failing the whole detail: the raw snapshot is still shown.
     */
    private MonthEndAdjustmentView monthEndAdjustment(PayrollCredit credit) {
        if (!credit.isMonthEndAdjustment()) {
            return null;
        }
        try {
            MonthEndAdjustmentSnapshot snapshot = MonthEndAdjustmentSnapshot.fromJson(objectMapper,
                    credit.getSettingsSnapshot());
            return snapshot == null ? null : MonthEndAdjustmentView.from(snapshot);
        } catch (JacksonException e) {
            log.warn("Month-end adjustment credit {} has a snapshot that can't be read as one; its detail shows the"
                    + " raw snapshot only", credit.getId(), e);
            return null;
        }
    }

    /**
     * The corrections list (plan §18 AS-65): one row per (correction header, payroll month), with the header's audit
     * fields and its correction credits of that month summed ({@link PayrollCreditRepository#findCorrectionRows}). The
     * order is fixed: newest posting first, then by header id, then by month. A {@code sort} on the request is ignored,
     * not refused (the rows are groups, so the credits list's sort columns don't apply). Admin names come from one
     * batched lookup for the page.
     *
     * @param companyId only this company's corrections, or {@code null} for every company
     * @param month     only the correction credits paid in this payroll month, or {@code null} for every month
     */
    public PageResponse<PayrollCorrectionRowView> listCorrections(UUID companyId, YearMonth month, Pageable pageable) {
        return listCorrections(companyId, month, null, pageable);
    }

    /**
     * The corrections list, optionally only one kind of correction (step 2a-3): attendance corrections, or a late
     * government notice's arrears. Otherwise as {@link #listCorrections(UUID, YearMonth, Pageable)}.
     *
     * @param companyId only this company's corrections, or {@code null} for every company
     * @param month     only the correction credits paid in this payroll month, or {@code null} for every month
     * @param source    only the corrections of this source, or {@code null} for both
     */
    public PageResponse<PayrollCorrectionRowView> listCorrections(UUID companyId, YearMonth month,
                                                                  CorrectionSource source, Pageable pageable) {
        Pageable unsorted = pageable.isPaged() ? PageRequest.of(pageable.getPageNumber(), pageable.getPageSize())
                : Pageable.unpaged();
        Page<CorrectionRow> page = credits.findCorrectionRows(companyId, month == null ? null : month.atDay(1),
                source == null ? null : source.name(), unsorted);
        List<CorrectionRow> rows = page.getContent();
        Set<UUID> adminIds = new HashSet<>();
        for (CorrectionRow row : rows) {
            addIfPresent(adminIds, row.getRequestedByAdminId());
            addIfPresent(adminIds, row.getApprovedByAdminId());
        }
        Map<UUID, String> adminNames = adminIds.isEmpty() ? Map.of() : adminActors.findNames(adminIds);
        List<PayrollCorrectionRowView> content = rows.stream()
                .map(row -> PayrollCorrectionRowView.from(row, adminNames))
                .toList();
        return new PageResponse<>(content, page.getNumber(), page.getSize(), page.getTotalElements(),
                page.getTotalPages(), page.isFirst(), page.isLast());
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
        if (criteria.toppedUp() != null) {
            predicates.add(PayrollCreditSpecifications.isToppedUp(criteria.toppedUp()));
        }
        if (criteria.belowMinimumWage() != null) {
            predicates.add(PayrollCreditSpecifications.isBelowMinimumWage(criteria.belowMinimumWage()));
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
                rate == null ? null : rate.name(), line.getLineKind(), line.getPaidBy(),
                rate == null ? null : rate.reportField(), rate == null ? null : rate.ratePercent(),
                line.getBaseAmount(), line.getAmount(), line.getNote());
    }

    /** When the first Salary day credit of a month-end adjustment's work month was released (one query). */
    private Instant monthSalaryFirstReleasedAt(PayrollCredit adjustment) {
        YearMonth workMonth = YearMonth.from(adjustment.getCreditDate());
        return credits.findFirstSalaryDayRelease(adjustment.getVacancyApplicationId(), workMonth.atDay(1),
                workMonth.atEndOfMonth());
    }

    /**
     * A credit's correction chain (plan §18 AS-65). A correction reads its header, the original it corrects and, in one
     * batch, its admins' names: at most three queries. An original reads the corrections posted against it: one query.
     */
    private Chain chainOf(PayrollCredit credit) {
        if (!credit.isCorrection()) {
            List<PayrollCreditDetailView.CorrectionCredit> posted = credits.findCorrectionsOf(credit.getId()).stream()
                    .map(c -> new PayrollCreditDetailView.CorrectionCredit(c.getId(), c.getPayrollCorrectionId(),
                            c.getPayrollYearMonth(), c.getStatus(), c.getGrossAmount(), c.getNetAmount(),
                            PayrollCreditView.isToRecover(c), c.getCreatedAt()))
                    .toList();
            return new Chain(null, null, posted);
        }
        // Both links are set on every correction (V83's CHECK); the reads are guarded anyway, so a missing row shows
        // as an empty block rather than failing the whole detail.
        PayrollCreditDetailView.CorrectionHeader header = Optional.ofNullable(credit.getPayrollCorrectionId())
                .flatMap(corrections::findById)
                .map(this::header)
                .orElse(null);
        PayrollCreditDetailView.OriginalCredit original = Optional.ofNullable(credit.getCorrectsCreditId())
                .flatMap(credits::findById)
                .map(o -> new PayrollCreditDetailView.OriginalCredit(o.getId(), o.getCreditType(), o.getCreditDate(),
                        o.getPayrollYearMonth(), o.getStatus(), o.getGrossAmount(), o.getNetAmount()))
                .orElse(null);
        return new Chain(header, original, null);
    }

    /** A correction header for the detail, its maker and checker named in one batched lookup. */
    private PayrollCreditDetailView.CorrectionHeader header(PayrollCorrection h) {
        Set<UUID> adminIds = new HashSet<>();
        addIfPresent(adminIds, h.getRequestedByAdminId());
        addIfPresent(adminIds, h.getApprovedByAdminId());
        Map<UUID, String> adminNames = adminIds.isEmpty() ? Map.of() : adminActors.findNames(adminIds);
        return new PayrollCreditDetailView.CorrectionHeader(h.getId(), h.getSource(), h.getAttendanceApprovalId(),
                h.getStatutoryCategoryVersionId(), h.getReason(), h.getChangeSummary(), h.getRequestedByAdminId(),
                PayrollCorrectionRowView.actor(h.getRequestedByAdminId(), adminNames), h.getApprovedByAdminId(),
                PayrollCorrectionRowView.actor(h.getApprovedByAdminId(), adminNames), h.isSelfApproved(),
                h.getCreatedAt());
    }

    private static void addIfPresent(Set<UUID> ids, UUID id) {
        if (id != null) {
            ids.add(id);
        }
    }

    /** The chain blocks of one credit: the first two for a correction, the list for an original. */
    private record Chain(PayrollCreditDetailView.CorrectionHeader correction,
                         PayrollCreditDetailView.OriginalCredit original,
                         List<PayrollCreditDetailView.CorrectionCredit> corrections) {
    }
}
