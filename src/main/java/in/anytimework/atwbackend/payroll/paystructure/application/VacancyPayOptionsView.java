package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The pay part of the company's vacancy form (plan §4.5, §10 {@code GET /pay-options}): every active Benefit and
 * Extra Pay component of the type's Pay Structure version in force today, with its default and limits. The form shows
 * a field only when {@code editable} (or, for Overtime Pay, when its {@code startsAfter} is editable); otherwise the
 * fixed value is used silently and shown read-only in the cost preview (plan §18 AJ-3). An inactive component is not
 * listed and not paid.
 *
 * @param effectiveFrom   the version's start date
 * @param overtimeOffered {@code true} when the version has an active Overtime Pay: only then does the form offer the
 *                        vacancy's "overtime allowed" switch, and only then may a vacancy allow overtime (plan §18
 *                        AJ-5). Always {@code false} for Piece Rate. Shown even when Overtime Pay's values are fixed
 */
public record VacancyPayOptionsView(PayStructureType vacancyType, UUID payStructureVersionId, int versionNo,
                                    LocalDate effectiveFrom, boolean overtimeOffered, List<Option> options) {

    /**
     * One component.
     *
     * @param unitLabel   the unit after the box, from the event or the pay rate: {@code (%)}, {@code (₹ per night
     *                    shift)}, {@code (×)}, {@code (days a month)}
     * @param paidWhen    the event's label for Extra Pay (e.g. {@code Night shift}); {@code null} for Benefits
     * @param baseText    the base in words, e.g. {@code Basic Pay}; {@code null} when the method has no base. For
     *                    Overtime Pay this is the one base set by admin: read-only for the company (§18 AB)
     * @param editable    {@code true} when the company may change the value (lower below upper)
     * @param startsAfter Overtime Pay only
     * @param legalMinimum the legal minimum in force today for Bonus (%), Salary EL (days) and Overtime (×);
     *                    {@code null} otherwise. A Bonus below it blocks publish; an Overtime below it only warns
     * @param note        a line to show under the option, or {@code null}. Festival Pay (step 2f, plan §18 AY-3): never
     *                    {@code editable}; each company festival sets its own multiplier, inside these limits
     */
    public record Option(UUID componentId, ComponentKind kind, PaySection section, String name,
                         CalculationMethod method, String unitLabel, String paidWhen, String baseText,
                         BigDecimal defaultValue, BigDecimal lowerLimit, BigDecimal upperLimit, boolean editable,
                         StartsAfterOption startsAfter, BigDecimal legalMinimum, String note) {
    }

    /** Overtime's "starts after" hours: shown only when {@code editable} (lower below upper). */
    public record StartsAfterOption(int defaultHours, int lowerLimit, int upperLimit, boolean editable) {
    }
}
