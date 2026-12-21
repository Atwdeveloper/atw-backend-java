package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditDeduction;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Resolves the stored, point-in-time {@link PayrollCreditDeduction} breakdown lines back into the same
 * {@link DeductionAmount} shape {@code DeductionLookupService.activeDeductionsFor} returns, so a caller
 * displaying "which deduction(s), how much, why" for an ALREADY-COMPUTED credit never has to re-derive
 * "what's currently active" for that date - a re-derivation that silently drops a ONE_TIME deduction from
 * the day it actually applied, the moment that deduction's own {@code appliedAt} gets set (see {@code
 * PayrollCreditDeduction}'s own Javadoc). {@link DeductionAmount#amount()} returned here is always the
 * ACTUAL amount applied to that specific credit, never the deduction's own nominal amount.
 */
@Component
@Transactional(readOnly = true)
public class DeductionBreakdownResolver {

    private final PayrollCreditDeductionRepository creditDeductions;
    private final WorkerDeductionRepository deductions;
    private final DeductionTypeNames typeNames;

    public DeductionBreakdownResolver(PayrollCreditDeductionRepository creditDeductions, WorkerDeductionRepository deductions,
                                      DeductionTypeNames typeNames) {
        this.creditDeductions = creditDeductions;
        this.deductions = deductions;
        this.typeNames = typeNames;
    }

    /** The breakdown for one credit - empty if nothing was ever deducted from it. */
    public List<DeductionAmount> resolveForCredit(UUID payrollCreditId) {
        return resolveForCredits(List.of(payrollCreditId)).getOrDefault(payrollCreditId, List.of());
    }

    /** Batch form - one DB round trip for a whole month's worth of credits, never one query per day (mirrors {@code resolveCompanyNames}'s own batch-resolve convention in this class's sibling report service). */
    public Map<UUID, List<DeductionAmount>> resolveForCredits(Collection<UUID> payrollCreditIds) {
        List<PayrollCreditDeduction> lines = creditDeductions.findByPayrollCreditIdIn(payrollCreditIds);
        if (lines.isEmpty()) {
            return Map.of();
        }
        Map<UUID, WorkerDeduction> byDeductionId = deductions
                .findAllById(lines.stream().map(PayrollCreditDeduction::getWorkerDeductionId).distinct().toList())
                .stream().collect(Collectors.toMap(WorkerDeduction::getId, d -> d));
        Map<UUID, String> names = typeNames.of(byDeductionId.values().stream().map(WorkerDeduction::getDeductionTypeId).toList());

        return lines.stream().collect(Collectors.groupingBy(PayrollCreditDeduction::getPayrollCreditId,
                Collectors.mapping(line -> toDeductionAmount(line, byDeductionId.get(line.getWorkerDeductionId()), names),
                        Collectors.toList())));
    }

    private static DeductionAmount toDeductionAmount(PayrollCreditDeduction line, WorkerDeduction deduction,
                                                     Map<UUID, String> names) {
        return new DeductionAmount(line.getWorkerDeductionId(), deduction.getDeductionTypeId(),
                names.get(deduction.getDeductionTypeId()), line.getAmount(), deduction.isRecurring(), deduction.getReason());
    }
}
