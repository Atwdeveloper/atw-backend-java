package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Backs {@link DeductionLookupService} with the real {@link WorkerDeductionRepository} - the only Spring
 * bean implementing that interface (see its own Javadoc for why this matters). Package-private, same
 * visibility convention as every other {@code *LookupServiceImpl} in this codebase.
 */
@Service
@Transactional(readOnly = true)
class DeductionLookupServiceImpl implements DeductionLookupService {

    /** Never {@code PENDING_APPROVAL}/{@code REJECTED} - an unapproved CUSTOM deduction must never silently reduce anyone's pay. */
    private static final List<DeductionApprovalStatus> USABLE_STATUSES =
            List.of(DeductionApprovalStatus.NOT_REQUIRED, DeductionApprovalStatus.APPROVED);

    private final WorkerDeductionRepository deductions;
    private final Clock clock;

    DeductionLookupServiceImpl(WorkerDeductionRepository deductions, Clock clock) {
        this.deductions = deductions;
        this.clock = clock;
    }

    @Override
    public List<DeductionAmount> activeDeductionsFor(UUID workerId, UUID companyId, LocalDate creditDate) {
        LocalDate effectiveCreditDate = creditDate != null ? creditDate : LocalDate.now(clock);
        return deductions.findActiveForCredit(workerId, companyId, USABLE_STATUSES).stream()
                // Never apply a deduction retroactively to a credit that happened before the deduction even existed.
                .filter(d -> !d.getCreatedAt().atZone(clock.getZone()).toLocalDate().isAfter(effectiveCreditDate))
                .map(d -> new DeductionAmount(d.getId(), d.getDeductionType(), d.getAmount(), d.isRecurring(), d.getReason()))
                .toList();
    }

    @Override
    @Transactional
    public void markApplied(UUID deductionId) {
        WorkerDeduction deduction = deductions.findByIdForUpdate(deductionId)
                .orElseThrow(() -> new ResourceNotFoundException("Worker deduction not found"));
        if (deduction.isRecurring()) {
            throw new IllegalStateException(
                    "markApplied must never be called for a RECURRING deduction (" + deductionId + ") - it has no \"already used\" concept.");
        }
        deduction.markApplied(clock.instant());
        deductions.save(deduction);
    }
}
