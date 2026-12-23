package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.engine.BenefitPayout;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTryView;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Try it's answer (#16, design §8.4, mockup-engine §4.1): the engine's result for one sample credit, plus the inputs
 * after the defaults, the date it was worked out for, the values it assumed and the statutory versions it applied.
 * Every amount is the engine's exact value with 6 decimals; rounding for display is the screen's job.
 */
public record PayStructureTryResponse(
        UUID structureId,
        PayStructureType vacancyType,
        UUID versionId,
        int versionNo,
        PayStructureVersionState state,
        @Schema(description = "The date the law and the settings were read for.") LocalDate asOf,
        @Schema(description = "The sample after the defaults.") InputsUsed inputsUsed,
        @Schema(description = "The values Try it uses that the request can't change, ending with the service fee.")
        List<Assumption> assumptions,
        @Schema(example = "8") BigDecimal serviceFeePercent,
        @Schema(example = "18") BigDecimal gstPercent,
        @Schema(description = "The statutory versions whose rows were applied: categories active in the law on "
                + "`asOf` and switched on in this version.")
        List<StatutoryVersionUsed> statutoryVersionsUsed,
        @Schema(description = "What the worker earns for the sample before any statutory deduction: the pay rate, × "
                + "hours on Hourly, × units on Piece Rate.", example = "1000.000000")
        BigDecimal earning,
        @Schema(description = "The minimum wage the sample must reach.", example = "283.000000")
        BigDecimal minimumWageFloor,
        @Schema(description = "The minimum-wage top-up billed to the company (0 when none).")
        BigDecimal minWageTopUp,
        @Schema(description = "A low-earning day: Basic was squeezed so Basic + inside Benefits fit the earning.")
        boolean lowDay,
        @Schema(description = "Some line came out below 0 (Activate blocks a version that does this).")
        boolean belowZero,
        @Schema(description = "How this type's Benefits are paid out.") BenefitPayout benefitPayout,
        @Schema(example = "With each credit") String benefitPayoutLabel,
        @Schema(description = "The earning lines: Pay Rate Breakup, then Benefits, then the Extra Pay in the sample.")
        List<Line> lines,
        @Schema(description = "The statutory rows of every applied category, worker and company.")
        List<StatutoryRow> statutoryRows,
        Totals totals,
        @Schema(description = "Overtime per hour; null when the version has no active Overtime Pay.")
        Overtime overtime,
        @Schema(description = "Paid per event (Extra Pay), in display order.") List<PaidPerEvent> paidPerEvent,
        @Schema(description = "Warnings and notes, verbatim.") List<Note> notes
) {
    /** The sample after the defaults; fields the type does not use are null. */
    public record InputsUsed(
            BigDecimal payRate,
            @Schema(nullable = true) BigDecimal hours,
            @Schema(nullable = true) BigDecimal units,
            int daysInMonth,
            @Schema(nullable = true) Integer workedShifts,
            BigDecimal minimumDailyWage,
            int workerAge,
            boolean esicEligible,
            boolean nightShift,
            BigDecimal employeePfAlreadyThisMonth,
            @Schema(description = "Every company choice of the version with the value used.")
            Map<UUID, BigDecimal> companyValues) {
    }

    @Schema(name = "PayStructureTryAssumption")
    public record Assumption(String label, String value, @Schema(nullable = true) String note) {
    }

    @Schema(name = "PayStructureTryStatutoryVersionUsed")
    public record StatutoryVersionUsed(UUID statutoryCategoryId, String code, String name, UUID versionId,
                                       LocalDate effectiveFrom) {
    }

    /** One earning line. */
    @Schema(name = "PayStructureTryLine", description = "One earning line.")
    public record Line(
            UUID componentId,
            String name,
            String payslipName,
            PaySection section,
            ComponentKind kind,
            BigDecimal amount,
            String formulaText,
            @Schema(description = "Inside the pay rate (the Breakup and Included benefits) or on top.")
            boolean insidePayRate,
            boolean countsAsWages,
            @Schema(description = "WALLET, or FUND for a Benefit held in its fund.") PayDestination goesTo,
            @Schema(description = "The on-top Bonus part on Extra Pay in an Included benefit's base (plan §18 F).")
            boolean extraPayPart) {
    }

    /** One statutory row. */
    @Schema(name = "PayStructureTryStatutoryRow", description = "One statutory row.")
    public record StatutoryRow(
            UUID statutoryCategoryId,
            String categoryCode,
            String categoryName,
            @Schema(description = "The statutory component (row) id, the same in every version of the category.")
            UUID statutoryComponentId,
            String name,
            PaidBy paidBy,
            BigDecimal base,
            BigDecimal ratePercent,
            BigDecimal amount,
            @Schema(nullable = true) String note) {
    }

    @Schema(name = "PayStructureTryTotals")
    public record Totals(
            @Schema(description = "Gross for the worker.") BigDecimal total,
            BigDecimal wages,
            @Schema(description = "The 50% rule's add-back to every statutory base.") BigDecimal addBack,
            BigDecimal workerStatutory,
            BigDecimal companyStatutory,
            @Schema(description = "Benefits held in their funds.") BigDecimal fund,
            @Schema(description = "Net to wallet.") BigDecimal wallet,
            @Schema(description = "Company payroll cost.") BigDecimal companyCost,
            BigDecimal fee,
            @Schema(description = "Company payroll cost + service fee.") BigDecimal beforeGst,
            BigDecimal gst,
            @Schema(description = "Total bill.") BigDecimal grandTotal) {
    }

    @Schema(name = "PayStructureTryOvertime")
    public record Overtime(UUID componentId, BigDecimal perHour, BigDecimal multiplier,
                           @Schema(example = "Basic Pay") String baseNames, int startsAfterHours) {
    }

    /** One Extra Pay item and what it pays per event. */
    public record PaidPerEvent(
            UUID componentId,
            String name,
            PayEvent event,
            @Schema(example = "Week-off worked") String eventLabel,
            @Schema(example = "week-off day") String unit,
            @Schema(description = "Already in the sample above (every shift, night shift) rather than its own credit.")
            boolean inSample,
            @Schema(description = "Per event; null for Cancellation Compensation (it comes from Payroll Settings).",
                    nullable = true)
            BigDecimal amount,
            String how) {
    }

    public record Note(PayResult.NoteKind kind, String text) {
    }

    public static PayStructureTryResponse from(PayStructureTryView v) {
        PayResult r = v.result();
        PayStructureTryView.InputsUsed in = v.inputsUsed();
        PayResult.Totals t = r.totals();
        PayResult.Overtime o = r.overtime();
        return new PayStructureTryResponse(v.structureId(), v.vacancyType(), v.versionId(), v.versionNo(), v.state(),
                v.asOf(),
                new InputsUsed(in.payRate(), in.hours(), in.units(), in.daysInMonth(), in.workedShifts(),
                        in.minimumDailyWage(), in.workerAge(), in.esicEligible(), in.nightShift(),
                        in.employeePfAlreadyThisMonth(), in.companyValues()),
                v.assumptions().stream().map(a -> new Assumption(a.label(), a.value(), a.note())).toList(),
                v.serviceFeePercent(), v.gstPercent(),
                v.statutoryVersionsUsed().stream().map(s -> new StatutoryVersionUsed(s.statutoryCategoryId(),
                        s.code(), s.name(), s.versionId(), s.effectiveFrom())).toList(),
                r.earning(), r.minimumWageFloor(), r.minWageTopUp(), r.lowDay(), r.belowZero(), r.benefitPayout(),
                r.benefitPayout() == null ? null : r.benefitPayout().label(),
                r.lines().stream().map(l -> new Line(l.componentId(), l.name(), l.payslipName(), l.section(),
                        l.kind(), l.amount(), l.formulaText(), l.insidePayRate(), l.countsAsWages(), l.goesTo(),
                        l.extraPayPart())).toList(),
                r.statutoryRows().stream().map(s -> new StatutoryRow(s.categoryId(), s.categoryCode(),
                        s.categoryName(), s.componentId(), s.name(), s.paidBy(), s.base(), s.ratePercent(),
                        s.amount(), s.note())).toList(),
                new Totals(t.total(), t.wages(), t.addBack(), t.workerStatutory(), t.companyStatutory(), t.fund(),
                        t.wallet(), t.companyCost(), t.fee(), t.beforeGst(), t.gst(), t.grandTotal()),
                o == null ? null : new Overtime(o.componentId(), o.perHour(), o.multiplier(), o.baseNames(),
                        o.startsAfterHours()),
                r.eventRows().stream().map(e -> new PaidPerEvent(e.componentId(), e.name(), e.event(),
                        e.event() == null ? null : e.event().label(), e.event() == null ? null : e.event().unit(),
                        e.inSample(), e.amount(), e.how())).toList(),
                r.notes().stream().map(n -> new Note(n.kind(), n.text())).toList());
    }
}
