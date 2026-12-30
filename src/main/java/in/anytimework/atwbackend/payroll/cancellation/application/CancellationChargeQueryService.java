package in.anytimework.atwbackend.payroll.cancellation.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationCharge;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeRepository;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeShare;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeShareRepository;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeStatus;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The admin screens of Cancellation Compensation (step 2h, plan §18 BB): the list, what each company owes, one charge
 * with its shares, and a Super Admin's void. Batched name lookups (one per table, never one per row). Permissions are
 * checked by the controller: {@code payroll.view_reports} to read, a Super Admin to void.
 */
@Service
@Transactional(readOnly = true)
public class CancellationChargeQueryService {

    static final String UNKNOWN_COMPANY = "Unknown company";
    static final String UNKNOWN_WORKER = "Unknown worker";

    private final CancellationChargeRepository charges;
    private final CancellationChargeShareRepository shares;
    private final CompanyLookupService companyLookup;
    private final WorkerLookupService workerLookup;
    private final AdminActorLookupService adminLookup;
    private final Clock clock;

    public CancellationChargeQueryService(CancellationChargeRepository charges,
                                          CancellationChargeShareRepository shares,
                                          CompanyLookupService companyLookup, WorkerLookupService workerLookup,
                                          AdminActorLookupService adminLookup, Clock clock) {
        this.charges = charges;
        this.shares = shares;
        this.companyLookup = companyLookup;
        this.workerLookup = workerLookup;
        this.adminLookup = adminLookup;
        this.clock = clock;
    }

    /** The charges, newest first by default; every filter optional. */
    public PageResponse<CancellationChargeView> list(UUID companyId, UUID vacancyId, CancellationChargeStatus status,
                                                     Pageable pageable) {
        List<Specification<CancellationCharge>> predicates = new ArrayList<>();
        if (companyId != null) {
            predicates.add((root, query, cb) -> cb.equal(root.get("companyId"), companyId));
        }
        if (vacancyId != null) {
            predicates.add((root, query, cb) -> cb.equal(root.get("vacancyId"), vacancyId));
        }
        if (status != null) {
            predicates.add((root, query, cb) -> cb.equal(root.get("status"), status));
        }
        Page<CancellationCharge> page = charges.findAll(Specifications.allOf(predicates), pageable);
        List<CancellationCharge> rows = page.getContent();
        Map<UUID, String> companies = companyNames(rows.stream().map(CancellationCharge::getCompanyId).toList());
        Map<UUID, String> admins = adminNames(rows);
        return PageResponse.from(page.map(c -> view(c, companies, admins, -1, List.of())));
    }

    /** One charge with its shares, by worker name. */
    public CancellationChargeView get(UUID id) {
        CancellationCharge charge = charges.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Cancellation Compensation not found"));
        return detail(charge);
    }

    /** What each company owes and hasn't paid yet, by company name. */
    public List<CancellationChargeView.CompanyAwaiting> awaitingByCompany() {
        List<CancellationChargeRepository.CompanyTotal> totals = charges.sumAwaitingPaymentByCompany();
        Map<UUID, String> companies = companyNames(totals.stream()
                .map(CancellationChargeRepository.CompanyTotal::getCompanyId).toList());
        return totals.stream()
                .map(t -> new CancellationChargeView.CompanyAwaiting(t.getCompanyId(),
                        companies.getOrDefault(t.getCompanyId(), UNKNOWN_COMPANY), t.getCharges(), t.getTotal()))
                .sorted(Comparator.comparing(CancellationChargeView.CompanyAwaiting::companyName)
                        .thenComparing(CancellationChargeView.CompanyAwaiting::companyId))
                .toList();
    }

    /**
     * A Super Admin cancels a charge still awaiting payment (ATW's own mistake), with a reason (plan §18 BB-8). The
     * vacancy change stays. The controller checks the Super Admin.
     *
     * @throws BusinessRuleException a charge that isn't awaiting payment (422)
     */
    @Transactional
    public CancellationChargeView voidCharge(UUID id, String reason, UUID adminId) {
        Objects.requireNonNull(reason, "reason");
        CancellationCharge charge = charges.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Cancellation Compensation not found"));
        if (charge.getStatus() != CancellationChargeStatus.AWAITING_PAYMENT) {
            throw new BusinessRuleException("Only a charge awaiting payment can be voided; this one is "
                    + charge.getStatus() + ".");
        }
        charge.voidCharge(reason.strip(), adminId, clock.instant());
        return detail(charges.save(charge));
    }

    private CancellationChargeView detail(CancellationCharge charge) {
        List<CancellationChargeShare> rows = shares.findByChargeId(charge.getId());
        Map<UUID, WorkerSummary> workers = workerLookup.getAll(rows.stream()
                .map(CancellationChargeShare::getWorkerId).distinct().toList());
        List<CancellationChargeView.Share> shareViews = rows.stream()
                .map(s -> {
                    WorkerSummary w = workers.get(s.getWorkerId());
                    return new CancellationChargeView.Share(s.getVacancyApplicationId(), s.getWorkerId(),
                            w != null ? w.workerCode() : null, w != null ? w.fullName() : UNKNOWN_WORKER,
                            s.getAmount());
                })
                .sorted(Comparator.comparing(CancellationChargeView.Share::workerName)
                        .thenComparing(CancellationChargeView.Share::vacancyApplicationId))
                .toList();
        return view(charge, companyNames(List.of(charge.getCompanyId())), adminNames(List.of(charge)), rows.size(),
                shareViews);
    }

    private static CancellationChargeView view(CancellationCharge c, Map<UUID, String> companies,
                                               Map<UUID, String> admins, int workersCharged,
                                               List<CancellationChargeView.Share> shareViews) {
        return new CancellationChargeView(c.getId(), c.getCompanyId(),
                companies.getOrDefault(c.getCompanyId(), UNKNOWN_COMPANY), c.getVacancyId(), c.getVacancyCode(),
                c.getVacancyType().name(), c.getAction().name(), c.getOldEndDate(), c.getLastKeptDay(),
                c.getFirstRemovedDay(), c.getShiftStartsAt(), c.getHoursBefore(), c.getWindowPercent(),
                c.getPayRate(), c.getOneDayWage(), c.getWorkersBooked(), c.getWorkersOnLeave(), workersCharged,
                c.getTotalAmount(), c.getStatus().name(), c.getRequestedBy(), c.getConfirmedByAdminId(),
                name(admins, c.getConfirmedByAdminId()), c.getConfirmedAt(), c.getVoidReason(),
                c.getVoidedByAdminId(), name(admins, c.getVoidedByAdminId()), c.getVoidedAt(), shareViews);
    }

    private static String name(Map<UUID, String> admins, UUID adminId) {
        return adminId == null ? null : admins.get(adminId);
    }

    private Map<UUID, String> adminNames(List<CancellationCharge> rows) {
        Set<UUID> ids = new HashSet<>();
        for (CancellationCharge c : rows) {
            if (c.getConfirmedByAdminId() != null) {
                ids.add(c.getConfirmedByAdminId());
            }
            if (c.getVoidedByAdminId() != null) {
                ids.add(c.getVoidedByAdminId());
            }
        }
        return ids.isEmpty() ? Map.of() : adminLookup.findNames(ids);
    }

    /** Company names in one batch; a company that can't be found is left out (never a failed read). */
    private Map<UUID, String> companyNames(List<UUID> companyIds) {
        Map<UUID, CompanySummary> existing = companyLookup.getExisting(companyIds.stream().distinct().toList());
        Map<UUID, String> names = new HashMap<>();
        existing.forEach((id, company) -> names.put(id, company.name()));
        return names;
    }
}
