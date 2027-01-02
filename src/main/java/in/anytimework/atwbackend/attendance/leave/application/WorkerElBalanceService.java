package in.anytimework.atwbackend.attendance.leave.application;

import in.anytimework.atwbackend.attendance.leave.domain.WorkerElBalance;
import in.anytimework.atwbackend.attendance.leave.domain.WorkerElBalanceRepository;
import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * EL (Earned Leave) day BALANCE tracking per (worker, company) - deliberately NOT the accrual engine
 * (the rate/schedule EL days build up by over time, e.g. "1.5 days per month worked") - that is a later,
 * payroll-engine-adjacent phase. This service only ever answers "how much is available" ({@link #get})
 * and lets an admin SET the accrued figure directly ({@link #setAccruedDays}) as an interim, manually-
 * operated stand-in until the real engine exists - every balance in this table should be read as "as of
 * the last time an admin manually updated it", not as a live, continuously-accruing figure.
 *
 * <p>Actual day-to-day CONSUMPTION of balance (drawing down 1 day when a SALARY worker's leave is
 * approved) is {@code LeaveApplicationService}'s own concern, via {@link WorkerElBalance#consume}
 * directly against {@link WorkerElBalanceRepository} - kept there, not duplicated here, since "approving
 * a leave day draws down EL" is leave-domain logic reusing the balance entity's own invariant, not a
 * balance-domain operation this service needs to expose publicly.</p>
 */
@Service
public class WorkerElBalanceService {

    private final WorkerElBalanceRepository balances;
    private final WorkerLookupService workerLookup;
    private final CompanyLookupService companyLookup;

    public WorkerElBalanceService(WorkerElBalanceRepository balances, WorkerLookupService workerLookup, CompanyLookupService companyLookup) {
        this.balances = balances;
        this.workerLookup = workerLookup;
        this.companyLookup = companyLookup;
    }

    /** Zero/zero for a worker-company pair with no balance row yet (never throws - "no balance recorded" and "zero balance" are the same thing to a caller). */
    @Transactional(readOnly = true)
    public WorkerElBalanceView get(UUID workerId, UUID companyId) {
        return balances.findByWorkerIdAndCompanyId(workerId, companyId)
                .map(WorkerElBalanceService::toView)
                .orElseGet(() -> new WorkerElBalanceView(workerId, companyId, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
    }

    /**
     * Sets the accrued balance DIRECTLY - the interim stand-in this class's own Javadoc describes.
     * Validates the worker/company themselves exist (never silently creates a balance row for an unknown
     * id) and that the new figure is not negative and not below days already used (the self-validating
     * {@link WorkerElBalance#setAccruedDays} backstops the latter; this is the caller-facing message).
     */
    @Transactional
    public WorkerElBalanceView setAccruedDays(UUID workerId, UUID companyId, BigDecimal elDaysAccrued) {
        if (elDaysAccrued == null || elDaysAccrued.signum() < 0) {
            throw new ValidationException("elDaysAccrued must be zero or positive.");
        }
        if (!workerLookup.exists(workerId)) {
            throw new ValidationException("Unknown worker.");
        }
        if (!companyLookup.exists(companyId)) {
            throw new ValidationException("Unknown company.");
        }
        WorkerElBalance balance = balances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)
                .orElseGet(() -> new WorkerElBalance(workerId, companyId));
        if (elDaysAccrued.compareTo(balance.getElDaysUsed()) < 0) {
            throw new ValidationException("Cannot set accrued EL days (" + elDaysAccrued + ") below days already used ("
                    + balance.getElDaysUsed() + ").");
        }
        balance.setAccruedDays(elDaysAccrued);
        return toView(balances.save(balance));
    }

    private static WorkerElBalanceView toView(WorkerElBalance balance) {
        return new WorkerElBalanceView(balance.getWorkerId(), balance.getCompanyId(), balance.getElDaysAccrued(),
                balance.getElDaysUsed(), balance.availableDays());
    }
}
