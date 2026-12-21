package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeduction;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.deduction.domain.DeductionType;
import in.anytimework.atwbackend.payroll.deduction.domain.DeductionTypeRepository;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads back the deduction lines saved with each credit ({@link PayrollCreditDeduction}): which worker deduction took
 * how much from which credit, and why. It never works out "what is active today" again: a ONE_TIME deduction is used
 * up once a credit takes it, so re-deriving it later would make it vanish from the day it was actually taken. The
 * amounts are always what was really taken from the credit (after the deduction walls), never the deduction's own
 * nominal amount.
 *
 * <p>Batched: one query per table whatever the number of credits (a month's credits at once).</p>
 */
@Component
@Transactional(readOnly = true)
public class DeductionBreakdownResolver {

    private final PayrollCreditDeductionRepository creditDeductions;
    private final WorkerDeductionRepository deductions;
    private final DeductionTypeNames typeNames;
    private final DeductionTypeRepository deductionTypes;

    public DeductionBreakdownResolver(PayrollCreditDeductionRepository creditDeductions,
                                      WorkerDeductionRepository deductions, DeductionTypeNames typeNames,
                                      DeductionTypeRepository deductionTypes) {
        this.creditDeductions = creditDeductions;
        this.deductions = deductions;
        this.typeNames = typeNames;
        this.deductionTypes = deductionTypes;
    }

    /** The lines of one credit; empty when nothing was deducted from it. */
    public List<DeductionAmount> resolveForCredit(UUID payrollCreditId) {
        return resolveForCredits(List.of(payrollCreditId)).getOrDefault(payrollCreditId, List.of());
    }

    /**
     * The lines of several credits, keyed by credit id (a credit with no lines is left out). Each line carries the
     * deduction type's current name and the deduction's reason.
     */
    public Map<UUID, List<DeductionAmount>> resolveForCredits(Collection<UUID> payrollCreditIds) {
        if (payrollCreditIds.isEmpty()) {
            return Map.of();
        }
        List<PayrollCreditDeduction> lines = creditDeductions.findByPayrollCreditIdIn(payrollCreditIds);
        if (lines.isEmpty()) {
            return Map.of();
        }
        Map<UUID, WorkerDeduction> byDeductionId = workerDeductions(lines);
        Map<UUID, String> names = typeNames.of(byDeductionId.values().stream()
                .map(WorkerDeduction::getDeductionTypeId).distinct().toList());

        return lines.stream().collect(Collectors.groupingBy(PayrollCreditDeduction::getPayrollCreditId,
                Collectors.mapping(line -> toDeductionAmount(line, byDeductionId.get(line.getWorkerDeductionId()), names),
                        Collectors.toList())));
    }

    /**
     * What each worker deduction took from these credits in total, one entry per deduction (the pay slip, design
     * §20.4). Ordered by the first credit each deduction was taken from, in the order the credit ids are given (pass
     * them oldest first). The amounts are the exact 6-decimal sums; the caller rounds.
     */
    public List<DeductionTotal> totalsForCredits(List<UUID> payrollCreditIdsInOrder) {
        if (payrollCreditIdsInOrder.isEmpty()) {
            return List.of();
        }
        List<PayrollCreditDeduction> lines = new ArrayList<>(creditDeductions.findByPayrollCreditIdIn(
                payrollCreditIdsInOrder));
        if (lines.isEmpty()) {
            return List.of();
        }
        Map<UUID, Integer> position = new HashMap<>();
        for (int i = 0; i < payrollCreditIdsInOrder.size(); i++) {
            position.putIfAbsent(payrollCreditIdsInOrder.get(i), i);
        }
        lines.sort(Comparator.comparingInt(l -> position.getOrDefault(l.getPayrollCreditId(), Integer.MAX_VALUE)));
        Map<UUID, BigDecimal> amountByDeduction = new LinkedHashMap<>();
        for (PayrollCreditDeduction line : lines) {
            amountByDeduction.merge(line.getWorkerDeductionId(), line.getAmount(), BigDecimal::add);
        }

        Map<UUID, WorkerDeduction> byDeductionId = workerDeductions(lines);
        Map<UUID, DeductionType> typesById = deductionTypes.findAllById(byDeductionId.values().stream()
                        .map(WorkerDeduction::getDeductionTypeId).distinct().toList()).stream()
                .collect(Collectors.toMap(DeductionType::getId, Function.identity()));
        List<DeductionTotal> out = new ArrayList<>();
        amountByDeduction.forEach((deductionId, amount) -> {
            WorkerDeduction deduction = byDeductionId.get(deductionId);
            UUID typeId = deduction == null ? null : deduction.getDeductionTypeId();
            DeductionType type = typeId == null ? null : typesById.get(typeId);
            out.add(new DeductionTotal(deductionId, typeId, payslipName(type),
                    deduction == null ? null : deduction.getReason(), amount));
        });
        return out;
    }

    private Map<UUID, WorkerDeduction> workerDeductions(List<PayrollCreditDeduction> lines) {
        return deductions.findAllById(lines.stream().map(PayrollCreditDeduction::getWorkerDeductionId).distinct()
                        .toList()).stream()
                .collect(Collectors.toMap(WorkerDeduction::getId, Function.identity()));
    }

    /** The type's payslip name, or its name when the payslip name is blank. */
    private static String payslipName(DeductionType type) {
        if (type == null) {
            return null;
        }
        return type.getPayslipName() == null || type.getPayslipName().isBlank() ? type.getName()
                : type.getPayslipName();
    }

    private static DeductionAmount toDeductionAmount(PayrollCreditDeduction line, WorkerDeduction deduction,
                                                     Map<UUID, String> names) {
        return new DeductionAmount(line.getWorkerDeductionId(), deduction.getDeductionTypeId(),
                names.get(deduction.getDeductionTypeId()), line.getAmount(), deduction.isRecurring(),
                deduction.getReason());
    }

    /**
     * What one worker deduction took from a set of credits in total.
     *
     * @param payslipName the deduction type's payslip name (its name when the payslip name is blank)
     * @param reason      why the deduction was raised
     * @param amount      the exact sum of its lines (6 decimals)
     */
    public record DeductionTotal(UUID deductionId, UUID deductionTypeId, String payslipName, String reason,
                                 BigDecimal amount) {
    }
}
