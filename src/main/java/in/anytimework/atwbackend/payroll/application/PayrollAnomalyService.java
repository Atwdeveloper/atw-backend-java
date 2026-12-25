package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Governing spec Sec 9.5: "Anomalies... go to a live worklist with inline fixes and ageing; payroll never
 * stops." This class only ever LISTS and RESOLVES - every anomaly is RAISED by
 * {@code PayrollCreditService} itself, at credit-computation time (see that class's own Javadoc), never
 * here. "Ageing" is read directly off {@code detectedAt} by the admin UI - no separate ageing computation
 * exists server-side, same "plain query, no aggregation system" ethos as every other report in this
 * codebase.
 *
 * <p>Step 2a-2 (plan §18 AS-62, AS-63): MONTH_NET_NEGATIVE and RELEASE_SHORTFALL are raised by the payroll
 * credit code too ({@code MonthNetCheck}, {@code PayrollCreditService}). A MONTH_NET_NEGATIVE resolves by
 * itself once the worker's net for the month is back at zero or more, so it can't be resolved here (422); its
 * month is on the view ({@link PayrollAnomalyView#periodMonth()}).</p>
 */
@Service
public class PayrollAnomalyService {

    private static final Set<String> ALLOWED_SORT = Set.of("anomalyType", "detectedAt", "resolved");
    /** The answer to a hand resolve of a MONTH_NET_NEGATIVE (plan §18 AS-62). */
    static final String RESOLVES_BY_ITSELF = "This anomaly resolves by itself once the worker's net for the month is "
            + "back at zero or more, so it can't be resolved by hand.";

    private final PayrollAnomalyRepository anomalies;
    private final Clock clock;

    public PayrollAnomalyService(PayrollAnomalyRepository anomalies, Clock clock) {
        this.anomalies = anomalies;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<PayrollAnomalyView> list(PayrollAnomalySearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<PayrollAnomaly>> predicates = new ArrayList<>();
        if (criteria.companyId() != null) {
            predicates.add(PayrollAnomalySpecifications.hasCompanyId(criteria.companyId()));
        }
        if (criteria.workerId() != null) {
            predicates.add(PayrollAnomalySpecifications.hasWorkerId(criteria.workerId()));
        }
        if (criteria.anomalyType() != null) {
            predicates.add(PayrollAnomalySpecifications.hasAnomalyType(criteria.anomalyType()));
        }
        if (criteria.resolved() != null) {
            predicates.add(PayrollAnomalySpecifications.hasResolved(criteria.resolved()));
        }
        Page<PayrollAnomaly> page = anomalies.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PayrollAnomalyService::toView));
    }

    /**
     * @throws BusinessRuleException for a MONTH_NET_NEGATIVE, which resolves by itself (plan §18 AS-62), or if already
     *                               resolved
     */
    @Transactional
    public PayrollAnomalyView resolve(UUID id, UUID resolvedByAdminId, String resolutionNote) {
        PayrollAnomaly anomaly = anomalies.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payroll anomaly not found"));
        if (anomaly.getAnomalyType() == PayrollAnomalyType.MONTH_NET_NEGATIVE) {
            throw new BusinessRuleException(RESOLVES_BY_ITSELF);
        }
        if (anomaly.isResolved()) {
            throw new BusinessRuleException("This anomaly is already resolved.");
        }
        anomaly.resolve(resolvedByAdminId, clock.instant(), resolutionNote);
        return toView(anomalies.save(anomaly));
    }

    private static PayrollAnomalyView toView(PayrollAnomaly a) {
        return new PayrollAnomalyView(a.getId(), a.getWorkerId(), a.getCompanyId(), a.getPayrollCreditId(), a.getAnomalyType(),
                a.getDetectedAt(), a.getDetails(), a.isResolved(), a.getResolvedAt(), a.getResolvedByAdminId(), a.getResolutionNote(),
                a.getPeriodYearMonth(), a.getStatutoryCategoryVersionId());
    }
}
