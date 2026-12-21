package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * The component form exactly as the admin sent it (design §6.4), before any rule or clean-up runs. Every field may
 * be {@code null}, and numbers are {@link BigDecimal}, on purpose: the checker must see "nothing typed", "5
 * decimals" or "1.5 hours" to answer with the mockup's own texts (V6, D11). If the DTO used {@code int} or
 * {@code @NotNull}, those mistakes would turn into a generic 400 instead.
 *
 * <p>The service maps {@code PayComponentRequest} to this record, then calls
 * {@link PayStructureRules#evaluateComponentSave}; validate and Save share that one call, so they can never
 * disagree.</p>
 *
 * @param insidePayRate        read only for Benefits ({@code null} = Not included); ignored elsewhere (D17)
 * @param companyMin           empty = the value (V8: "lower = upper" means fixed and hidden)
 * @param statutoryCategoryIds the tick columns; order kept, duplicates and {@code null}s ignored
 * @param baseComponentIds     "Of which components?"; stored in candidate order (R26)
 * @param startsAfterDefault   Overtime only: the three hours must all be sent (D11)
 */
public record ComponentDraft(
        String name,
        String payslipName,
        CalculationMethod calculationMethod,
        BigDecimal value,
        Boolean insidePayRate,
        BigDecimal companyMin,
        BigDecimal companyMax,
        Boolean countsAsWages,
        List<UUID> statutoryCategoryIds,
        List<UUID> baseComponentIds,
        Boolean applyBonusCeiling,
        PayEvent paidWhen,
        BigDecimal startsAfterDefault,
        BigDecimal startsAfterMin,
        BigDecimal startsAfterMax) {

    public ComponentDraft {
        // Copies that accept null elements (List.copyOf would throw on them); the checker ignores the nulls.
        statutoryCategoryIds = statutoryCategoryIds == null ? null : unmodifiable(statutoryCategoryIds);
        baseComponentIds = baseComponentIds == null ? null : unmodifiable(baseComponentIds);
    }

    /**
     * The form as the dialog opens it for a saved component: every field as stored. Saving it unchanged is a no-op
     * edit (the parity test's "no-op validate"), and tests change one field from here.
     */
    public static ComponentDraft from(ComponentSpec spec) {
        StartsAfter startsAfter = spec.startsAfter();
        return new ComponentDraft(spec.name(), spec.payslipName(), spec.method(), spec.value(),
                spec.insidePayRate(), spec.companyMin(), spec.companyMax(), spec.countsAsWages(),
                new ArrayList<>(spec.statutoryCategoryIds()), new ArrayList<>(spec.baseComponentIds()),
                spec.applyBonusCeiling(), spec.paidWhen(),
                startsAfter == null ? null : BigDecimal.valueOf(startsAfter.defaultHours()),
                startsAfter == null ? null : BigDecimal.valueOf(startsAfter.minHours()),
                startsAfter == null ? null : BigDecimal.valueOf(startsAfter.maxHours()));
    }

    /** A copy with another name. */
    public ComponentDraft withName(String newName) {
        return new ComponentDraft(newName, payslipName, calculationMethod, value, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with another payslip name. */
    public ComponentDraft withPayslipName(String newPayslipName) {
        return new ComponentDraft(name, newPayslipName, calculationMethod, value, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with another method. */
    public ComponentDraft withMethod(CalculationMethod newMethod) {
        return new ComponentDraft(name, payslipName, newMethod, value, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with another value. */
    public ComponentDraft withValue(BigDecimal newValue) {
        return new ComponentDraft(name, payslipName, calculationMethod, newValue, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with another "Included" choice (Benefits only). */
    public ComponentDraft withInsidePayRate(Boolean newInside) {
        return new ComponentDraft(name, payslipName, calculationMethod, value, newInside, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with other company limits. */
    public ComponentDraft withLimits(BigDecimal newMin, BigDecimal newMax) {
        return new ComponentDraft(name, payslipName, calculationMethod, value, insidePayRate, newMin, newMax,
                countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with other ticks and "counts as wages". */
    public ComponentDraft withTicks(List<UUID> newTicks, Boolean newCountsAsWages) {
        return new ComponentDraft(name, payslipName, calculationMethod, value, insidePayRate, companyMin,
                companyMax, newCountsAsWages, newTicks, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with another base list. */
    public ComponentDraft withBase(List<UUID> newBase) {
        return new ComponentDraft(name, payslipName, calculationMethod, value, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, newBase, applyBonusCeiling, paidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with another government-ceiling tick. */
    public ComponentDraft withApplyBonusCeiling(Boolean newCeiling) {
        return new ComponentDraft(name, payslipName, calculationMethod, value, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, newCeiling, paidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with another "Paid when" event. */
    public ComponentDraft withPaidWhen(PayEvent newPaidWhen) {
        return new ComponentDraft(name, payslipName, calculationMethod, value, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, newPaidWhen,
                startsAfterDefault, startsAfterMin, startsAfterMax);
    }

    /** A copy with other "starts after" hours. */
    public ComponentDraft withStartsAfter(BigDecimal newDefault, BigDecimal newMin, BigDecimal newMax) {
        return new ComponentDraft(name, payslipName, calculationMethod, value, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                newDefault, newMin, newMax);
    }

    private static List<UUID> unmodifiable(List<UUID> ids) {
        return Collections.unmodifiableList(new ArrayList<>(ids));
    }
}
