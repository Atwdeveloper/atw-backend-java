package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One statutory row as saved in one version.
 *
 * @param componentId the row's identity (the same across versions) - send it back in a change to keep the row
 * @param rateId      this version's rate row (what a credit stores)
 * @param moveToName  the name, in this version, of the row an age rule moves the amount to
 */
public record StatutoryRowView(
        UUID componentId,
        UUID rateId,
        int displayOrder,
        String name,
        PaidBy paidBy,
        String reportField,
        boolean active,
        BigDecimal ratePercent,
        BigDecimal wageCeiling,
        Integer stopAtAge,
        UUID moveToComponentId,
        String moveToName,
        StatutoryRounding rounding
) {
}
