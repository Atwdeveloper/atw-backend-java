package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What one engine run gives back (design §7.1, mockup-engine §4.1): the earning lines, the statutory rows, the totals,
 * overtime per hour, what each Extra Pay item pays per event, and the notes, all keyed by ids, so a rename never
 * breaks a caller (D26).
 *
 * <p><b>Money:</b> every amount is a {@link BigDecimal} with exactly 6 decimals, rounded HALF_UP once at the end; the
 * totals are summed from the unrounded amounts and then rounded (D12). So two lines may not add up to the total in
 * the last decimal; compare with {@code compareTo}, never {@code equals} on different scales.</p>
 *
 * <p><b>Odd structures never throw:</b> when the version has no active Basic Pay or Balance of Pay Rate,
 * {@link #error()} carries the mockup's message, and there are no lines, statutory rows, event rows or notes, no
 * overtime, {@code belowZero} is {@code false}, and every total is 0 (mockup L605-606, L988). {@code earning} and
 * {@code minimumWageFloor} are still filled in, as the mockup computes them before it checks.</p>
 *
 * @param error            {@code null}, or the reason nothing could be worked out (shown as-is, e.g. a 422 message)
 * @param earning          E: what the credit earns before any top-up (Try it's Salary month / Daily: the rate; a
 *                         Salary day: salary ÷ days in month; Hourly: rate × hours; Piece Rate: rate × units). An Extra
 *                         Pay credit ({@link CreditKind#extraPayCredit()}): the Extra Pay it pays for its event
 * @param minimumWageFloor the minimum wage Basic Pay may not go below for this credit (an Extra Pay credit: that of
 *                         its day, whose pay it is worked out on)
 * @param minWageTopUp     the Minimum-wage top-up added to the earning and billed to the company (0 when none); the
 *                         lines already include it. Always 0 on an Extra Pay credit: the top-up belongs to the day
 *                         credit, though the day pay it uses is the topped-up day
 * @param lowDay           a Piece Rate day credit below minimum wage while the top-up switch is Off (the RM's list);
 *                         never set on an Extra Pay credit
 * @param belowZero        whether any earning line (an Extra Pay part included) or any "Paid per event" amount is
 *                         below −{@link PayCalculator#EPSILON} (−0.000000001) <b>before rounding</b>: the activation
 *                         sample's {@code Some line goes below 0 at sample pay rates} test (design D10, rules
 *                         {@code SampleOutcome.negativeLine}). It is worked out on the exact amounts because the
 *                         amounts in this result are rounded to 6 decimals, so a tiny negative such as a Festival Pay of
 *                         −0.0000000849 shows as {@code 0.000000} here and could not be seen otherwise. Statutory rows
 *                         and totals are not part of it (the mockup checks earning lines only)
 * @param benefitPayout    the payout setting used for this structure type
 * @param lines            the earning lines in the order the mockup shows them: the Pay Rate Breakup, the Included
 *                         benefits, the Extra Pay paid in this credit, the Extra Pay parts of Included benefits, then
 *                         the Not-included benefits. An Extra Pay credit has no Breakup or Included lines (it is never
 *                         split), and its Not-included benefits are only the % ones that come to more than ₹0
 * @param overtime         overtime per hour, or {@code null} when there is no active Overtime Pay (or on error)
 * @param eventRows        one row per active Extra Pay item, in display order ("Paid per event")
 * @param notes            verbatim, in the mockup's order
 */
public record PayResult(
        String error,
        BigDecimal earning,
        BigDecimal minimumWageFloor,
        BigDecimal minWageTopUp,
        boolean lowDay,
        boolean belowZero,
        BenefitPayout benefitPayout,
        List<Line> lines,
        List<StatutoryRow> statutoryRows,
        Totals totals,
        Overtime overtime,
        List<EventRow> eventRows,
        List<Note> notes) {

    public PayResult {
        Objects.requireNonNull(totals, "totals");
        lines = lines == null ? List.of() : List.copyOf(lines);
        statutoryRows = statutoryRows == null ? List.of() : List.copyOf(statutoryRows);
        eventRows = eventRows == null ? List.of() : List.copyOf(eventRows);
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    /** Whether the structure could not be worked out (see {@link #error()}). */
    public boolean hasError() {
        return error != null;
    }

    /** Overtime pay for one overtime hour (6 dp), or {@code null} when there is no active Overtime Pay. */
    public BigDecimal overtimePerHour() {
        return overtime == null ? null : overtime.perHour();
    }

    /**
     * One earning line. A component can have two lines: an Included benefit whose base holds Extra Pay gets its
     * "Extra Pay part" as a second, on-top line with the same {@code componentId} (decision F, plan §18 F), marked by
     * {@code extraPayPart}.
     *
     * @param section       the component's section
     * @param amount        6 dp
     * @param formulaText   the formula in words, with the value actually used (the company's choice when there is
     *                      one); for Extra Pay paid more than once, with {@code × 26 shifts} appended
     * @param insidePayRate fixed by section (D17): Pay Rate Breakup → {@code true}; Benefits → Included or not (an
     *                      Extra Pay part is always {@code false}); Extra Pay → {@code false}
     * @param countsAsWages the component's "counts as wages" flag (the 50% rule's wages)
     * @param goesTo        {@link PayDestination#FUND} for Benefits lines when the payout setting is "Into the fund"
     * @param extraPayPart  {@code true} only for the on-top Extra Pay part of an Included benefit
     */
    public record Line(
            UUID componentId,
            String name,
            String payslipName,
            PaySection section,
            ComponentKind kind,
            BigDecimal amount,
            String formulaText,
            boolean insidePayRate,
            boolean countsAsWages,
            PayDestination goesTo,
            boolean extraPayPart) {
    }

    /**
     * One statutory row of one category.
     *
     * @param componentId the statutory component id
     * @param base        the category's base: the ticked lines plus the 50% add-back when the category applies it (6 dp)
     * @param ratePercent the row's rate as given in the law
     * @param amount      6 dp, after the age move and the ceiling cap
     * @param note        {@code null}, or e.g. {@code capped: ₹1,750.00 already this month (all companies), max ₹1,800.00 a month}
     */
    public record StatutoryRow(
            UUID categoryId,
            String categoryCode,
            String categoryName,
            UUID componentId,
            String name,
            PaidBy paidBy,
            BigDecimal base,
            BigDecimal ratePercent,
            BigDecimal amount,
            String note) {
    }

    /**
     * The totals, each 6 dp, each summed from unrounded amounts (D12).
     *
     * @param total            every earning line ("Gross for the worker", top-up included)
     * @param wages            the lines that count as wages
     * @param addBack          the 50% rule's add-back: how far the non-wage part is above half the total
     * @param workerStatutory  the Worker statutory rows (off the wallet)
     * @param companyStatutory the Company statutory rows (on the bill)
     * @param fund             the Benefits held in their funds (0 unless the payout setting is "Into the fund")
     * @param wallet           total − worker statutory − fund
     * @param companyCost      total + company statutory ("Company payroll cost")
     * @param fee              total × service fee % ÷ 100
     * @param beforeGst        company cost + fee
     * @param gst              (company cost + fee) × GST % ÷ 100
     * @param grandTotal       company cost + fee + GST ("Total bill")
     */
    public record Totals(
            BigDecimal total,
            BigDecimal wages,
            BigDecimal addBack,
            BigDecimal workerStatutory,
            BigDecimal companyStatutory,
            BigDecimal fund,
            BigDecimal wallet,
            BigDecimal companyCost,
            BigDecimal fee,
            BigDecimal beforeGst,
            BigDecimal gst,
            BigDecimal grandTotal) {
    }

    /**
     * Overtime per hour (mockup {@code overtimePerHour} 747-758).
     *
     * @param perHour          what one overtime hour pays (6 dp)
     * @param multiplier       the multiple used (the company's choice, or the component's value)
     * @param baseNames        the base names joined with {@code " + "}, or {@code —}
     * @param startsAfterHours the default "starts after" hours (1 when the component has none)
     */
    public record Overtime(UUID componentId, BigDecimal perHour, BigDecimal multiplier, String baseNames,
                           int startsAfterHours) {
    }

    /**
     * What one active Extra Pay item pays per event (mockup {@code eventPayRows} 774-788, the "Paid per event" table).
     *
     * @param inSample {@code true} for the every-shift and night-shift events, which the sample above already pays
     *                 ("in the sample above"); every other event is its own credit ("own credit")
     * @param amount   per event (6 dp), or {@code null} for Cancellation Compensation (it comes from Payroll Settings)
     * @param how      the formula in words
     */
    public record EventRow(UUID componentId, String name, PayEvent event, boolean inSample, BigDecimal amount,
                           String how) {
    }

    /** One note under the result: {@link NoteKind#WARN} (amber in the mockup) or {@link NoteKind#NOTE} (grey). */
    public record Note(NoteKind kind, String text) {

        public Note {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(text, "text");
        }
    }

    /** The mockup's two note styles: {@code warn} and {@code note}. */
    public enum NoteKind {
        WARN,
        NOTE
    }
}
