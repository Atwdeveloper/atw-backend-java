package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollRate;
import in.anytimework.atwbackend.payroll.domain.PayrollRateRepository;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Statutory/payroll numeric constant per {@link in.anytimework.atwbackend.payroll.domain.PayrollRateType},
 * effective-dated - a near-exact structural twin of {@code MinimumWageRateService} (see that class's
 * Javadoc for the full reasoning this entire application layer follows): no update/edit of an existing
 * rate's value (a rate change is always a new version - see {@link PayrollRate}'s Javadoc) and
 * consequently no delete/bulk-delete either - this table is an append-only statutory-constant history.
 * Authorization ({@code payroll_rate.view/create/toggle_status}) is enforced at the controller.
 */
@Service
public class PayrollRateService {

    /** Real, directly queryable scalar columns only - see {@link SortValidation}'s Javadoc for why. */
    private static final Set<String> ALLOWED_SORT = Set.of("rateType", "effectiveFrom", "rateValue", "status", "createdAt");

    /** Same as {@link #ALLOWED_SORT} minus "status" - every row {@link #listCurrent} returns is ACTIVE by construction. */
    private static final Set<String> ALLOWED_SORT_CURRENT = Set.of("rateType", "effectiveFrom", "rateValue", "createdAt");

    private final PayrollRateRepository rates;
    private final Clock clock;

    PayrollRateService(PayrollRateRepository rates, Clock clock) {
        this.rates = rates;
        this.clock = clock;
    }

    /** Paged: payroll_rate is append-only, growing with every rate change over the years. */
    @Transactional(readOnly = true)
    public PageResponse<PayrollRateView> list(PayrollRateSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<PayrollRate>> predicates = new ArrayList<>();
        if (criteria.rateTypes() != null && !criteria.rateTypes().isEmpty()) {
            predicates.add(PayrollRateSpecifications.hasRateType(criteria.rateTypes()));
        }
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(PayrollRateSpecifications.hasStatuses(criteria.statuses()));
        }
        Page<PayrollRate> page = rates.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PayrollRateService::toView));
    }

    /**
     * The main admin "Payroll Rates" screen's listing: exactly one row per {@code rateType} - whichever
     * version is currently in force as of {@code asOf} (defaults to today). Uses the IDENTICAL
     * effective-rate rule as {@code PayrollRateLookupServiceImpl.getRateValue}.
     */
    @Transactional(readOnly = true)
    public PageResponse<PayrollRateView> listCurrent(PayrollRateSearchCriteria criteria, LocalDate asOf, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT_CURRENT);
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        List<UUID> currentIds = rates.findCurrentRateIds(effectiveAsOf);
        if (currentIds.isEmpty()) {
            return PageResponse.from(Page.empty(pageable));
        }
        List<Specification<PayrollRate>> predicates = new ArrayList<>();
        predicates.add(PayrollRateSpecifications.hasIds(Set.copyOf(currentIds)));
        if (criteria.rateTypes() != null && !criteria.rateTypes().isEmpty()) {
            predicates.add(PayrollRateSpecifications.hasRateType(criteria.rateTypes()));
        }
        Page<PayrollRate> page = rates.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(PayrollRateService::toView));
    }

    @Transactional(readOnly = true)
    public PayrollRateView get(UUID id) {
        return toView(findOrThrow(id));
    }

    @Transactional
    public PayrollRateView create(CreatePayrollRateCommand command) {
        if (rates.existsByRateTypeAndEffectiveFromAndStatus(command.rateType(), command.effectiveFrom(), ActiveStatus.ACTIVE)) {
            throw new ConflictException("An active rate for " + command.rateType() + " already exists effective from "
                    + command.effectiveFrom() + ". Deactivate it first if this is a correction, then create the new version.");
        }
        PayrollRate rate = new PayrollRate(command.rateType(), command.rateValue(), command.effectiveFrom());
        rate = rates.save(rate);
        return toView(rate);
    }

    @Transactional
    public PayrollRateView updateStatus(UUID id, ActiveStatus status) {
        PayrollRate rate = findOrThrow(id);
        applyStatus(rate, status);
        rate = rates.save(rate);
        return toView(rate);
    }

    @Transactional
    public BulkActionResult bulkUpdateStatus(Set<UUID> ids, ActiveStatus status) {
        List<BulkActionFailure> failures = new ArrayList<>();
        int successCount = 0;
        for (UUID id : ids) {
            try {
                PayrollRate rate = findOrThrow(id);
                applyStatus(rate, status);
                rates.save(rate);
                successCount++;
            } catch (ResourceNotFoundException e) {
                failures.add(new BulkActionFailure(id, "Not found"));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    private void applyStatus(PayrollRate rate, ActiveStatus status) {
        if (status == ActiveStatus.ACTIVE) {
            rate.activate();
        } else {
            rate.deactivate();
        }
    }

    private PayrollRate findOrThrow(UUID id) {
        return rates.findById(id).orElseThrow(() -> new ResourceNotFoundException("Payroll rate not found"));
    }

    private static PayrollRateView toView(PayrollRate rate) {
        return new PayrollRateView(rate.getId(), rate.getRateType(), rate.getRateValue(), rate.getEffectiveFrom(), rate.getStatus());
    }
}
