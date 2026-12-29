package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Backs {@link DeductionLookupService} with the real repositories - the only Spring bean implementing that interface.
 * Package-private, same visibility convention as every other {@code *LookupServiceImpl} in this codebase. Every method
 * runs in the caller's (the credit writer's) transaction: the row locks {@link #dueFor} takes are held until the credit
 * is saved, and a failed credit rolls back the marks with it.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class DeductionLookupServiceImpl implements DeductionLookupService {

    /** Never {@code PENDING_APPROVAL}/{@code REJECTED} - an unapproved deduction must never silently reduce anyone's pay. */
    static final List<DeductionApprovalStatus> USABLE_STATUSES =
            List.of(DeductionApprovalStatus.NOT_REQUIRED, DeductionApprovalStatus.APPROVED);

    private final WorkerDeductionRepository deductions;
    private final PayrollCreditDeductionRepository lines;
    private final DeductionTypeNames typeNames;
    private final Clock clock;

    DeductionLookupServiceImpl(WorkerDeductionRepository deductions, PayrollCreditDeductionRepository lines,
                               DeductionTypeNames typeNames, Clock clock) {
        this.deductions = deductions;
        this.lines = lines;
        this.typeNames = typeNames;
        this.clock = clock;
    }

    @Override
    public List<DeductionAmount> dueFor(UUID vacancyApplicationId, UUID workerId, LocalDate creditDate) {
        Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(creditDate, "creditDate");
        List<WorkerDeduction> due = deductions.findDueForCredit(vacancyApplicationId, workerId, creditDate,
                USABLE_STATUSES);
        if (due.isEmpty()) {
            return List.of(); // the common case: no second query
        }
        Map<UUID, BigDecimal> taken = takenSoFar(due.stream().filter(d -> !d.isRecurring())
                .map(WorkerDeduction::getId).toList());
        Map<UUID, String> names = typeNames.of(due.stream().map(WorkerDeduction::getDeductionTypeId).toList());
        List<DeductionAmount> result = new ArrayList<>(due.size());
        for (WorkerDeduction d : due) {
            BigDecimal amount = d.isRecurring()
                    ? d.getAmount()
                    : d.getAmount().subtract(taken.getOrDefault(d.getId(), BigDecimal.ZERO));
            if (amount.signum() <= 0) {
                // Everything taken but never marked (cannot happen through the credit writer); mark it now and skip it.
                markFullyRecovered(d.getId());
                continue;
            }
            result.add(new DeductionAmount(d.getId(), d.getDeductionTypeId(), names.get(d.getDeductionTypeId()),
                    amount, d.isRecurring(), d.getReason()));
        }
        return result;
    }

    @Override
    public void markFullyRecovered(UUID deductionId) {
        deductions.markFullyRecovered(deductionId, clock.instant());
    }

    @Override
    public int reopenAfterForfeit(Collection<UUID> forfeitedCreditIds) {
        if (forfeitedCreditIds.isEmpty()) {
            return 0;
        }
        return deductions.reopenRecoveredBy(forfeitedCreditIds, clock.instant());
    }

    private Map<UUID, BigDecimal> takenSoFar(List<UUID> oneTimeIds) {
        if (oneTimeIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, BigDecimal> taken = new HashMap<>();
        for (PayrollCreditDeductionRepository.DeductionTaken row : lines.sumTakenByDeduction(oneTimeIds)) {
            taken.put(row.getDeductionId(), row.getTaken());
        }
        return taken;
    }
}
