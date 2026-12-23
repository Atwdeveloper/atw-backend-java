package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * A statutory category's rules and rows as one plain value: either a saved version, or a proposed one. The rule
 * checker, the change list and the impact sample all work on this shape, with no database involved.
 */
public record StatutorySnapshot(
        boolean categoryActive,
        EligibilityRule eligibilityRule,
        BigDecimal wageLimit,
        EligibilityPeriod eligibilityPeriod,
        boolean applyFiftyPercentRule,
        List<Row> rows
) {

    public StatutorySnapshot {
        rows = rows == null ? List.of() : List.copyOf(rows);
    }

    /** One row. {@code componentId} is {@code null} for a row being added by this change. */
    public record Row(
            UUID componentId,
            String name,
            PaidBy paidBy,
            String reportField,
            boolean active,
            BigDecimal ratePercent,
            BigDecimal wageCeiling,
            Integer stopAtAge,
            UUID moveToComponentId,
            StatutoryRounding rounding
    ) {
    }
}
