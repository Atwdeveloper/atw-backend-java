package in.anytimework.atwbackend.payroll.application.lookup;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A vacancy's cost quote (plan §4.5 "live cost box", §9.3 {@code quote_snapshot}): the same engine as Try it and
 * payroll, run on the vacancy's facts. It quotes one month for Salary and one shift for Daily, Hourly and Piece Rate,
 * with Try it's defaults for what a vacancy doesn't know yet (worker age 30, ESIC eligible, no PF so far this month,
 * a 30-day month). Every amount is 6 dp, like the engine's; rounding happens on the payslip.
 *
 * @param quotedFor      what the quote covers in words, e.g. {@code One shift of 8 h}
 * @param payableHours   the shift's paid hours (shift length minus an unpaid lunch); {@code null} for Salary
 * @param minimumWage    the minimum-wage check publish runs (§6.3)
 * @param grossPayPerDay Salary and Daily: the pay rate plus the Benefits paid on top, for one day (Salary: the month
 *                       ÷ the "salary minimum-wage check: days" setting), compared with the designation's daily
 *                       gross pay cap at publish; {@code null} for Hourly and Piece Rate
 * @param blocks         what stops publishing (bonus below the legal minimum, a missing legal limit, minimum wage);
 *                       the cost box shows them in red, and publish refuses while any is listed
 * @param warnings       allowed, but shown (overtime below 2×)
 */
public record VacancyPayQuote(
        UUID payStructureVersionId,
        int versionNo,
        LocalDate asOf,
        String quotedFor,
        BigDecimal payRate,
        BigDecimal payableHours,
        boolean nightShift,
        BigDecimal minimumDailyWage,
        MinimumWageCheck minimumWage,
        BigDecimal grossPayPerDay,
        List<Line> lines,
        List<StatutoryRow> statutoryRows,
        Totals totals,
        Overtime overtime,
        List<EventPay> paidPerEvent,
        List<ValueUsed> valuesUsed,
        List<String> blocks,
        List<String> warnings,
        List<String> notes,
        List<StatutoryVersionUsed> statutoryVersions,
        Assumptions assumptions) {

    public VacancyPayQuote {
        lines = List.copyOf(lines);
        statutoryRows = List.copyOf(statutoryRows);
        paidPerEvent = List.copyOf(paidPerEvent);
        valuesUsed = List.copyOf(valuesUsed);
        blocks = List.copyOf(blocks);
        warnings = List.copyOf(warnings);
        notes = List.copyOf(notes);
        statutoryVersions = List.copyOf(statutoryVersions);
    }

    /**
     * This quote with other {@code blocks} and {@code warnings}, every other field unchanged. Step 2e saves a pay terms
     * change's quote with the checks the change was finally judged by (a minimum-wage failure the current terms
     * already had is a warning there, not a block), so a saved period's quote never lists a block that didn't refuse
     * it.
     */
    public VacancyPayQuote withChecks(List<String> newBlocks, List<String> newWarnings) {
        return new VacancyPayQuote(payStructureVersionId, versionNo, asOf, quotedFor, payRate, payableHours, nightShift,
                minimumDailyWage, minimumWage, grossPayPerDay, lines, statutoryRows, totals, overtime, paidPerEvent,
                valuesUsed, newBlocks, newWarnings, notes, statutoryVersions, assumptions);
    }

    /**
     * The minimum-wage check (§6.3): the pay rate after the Included Benefits (Bonus and EL inside the rate) must
     * reach minimum wage ÷ normal hours for each paid hour. Salary is checked on the "salary minimum-wage check: days"
     * setting (26). Piece Rate is never checked ({@code applies = false}).
     *
     * @param hourlyWageAfterBenefits the pay rate after the Included Benefits, per paid hour; {@code null} for Piece Rate
     * @param minimumHourlyWage       the minimum daily wage ÷ normal hours
     * @param minimumPayRate          when the check fails: the lowest pay rate that passes; otherwise {@code null}
     */
    public record MinimumWageCheck(boolean applies, boolean passed, BigDecimal hourlyWageAfterBenefits,
                                   BigDecimal minimumHourlyWage, BigDecimal minimumPayRate, String message) {
    }

    /** One earning line, as the engine wrote it ({@code section}: PAY_RATE_BREAKUP, BENEFITS or EXTRA_PAY). */
    @Schema(name = "VacancyPayQuoteLine", description = "One earning line, as the engine wrote it (`section`: "
            + "PAY_RATE_BREAKUP, BENEFITS or EXTRA_PAY).")
    public record Line(UUID componentId, String name, String section, BigDecimal amount, String how,
                       boolean extraPayPart) {
    }

    /** One statutory row ({@code paidBy}: WORKER or COMPANY). */
    @Schema(name = "VacancyPayQuoteStatutoryRow", description = "One statutory row (`paidBy`: WORKER or COMPANY).")
    public record StatutoryRow(String categoryCode, String name, String paidBy, BigDecimal base,
                               BigDecimal ratePercent, BigDecimal amount, String note) {
    }

    /** The engine's totals: see {@code PayResult.Totals}. {@code grandTotal} is the company's bill with GST. */
    @Schema(name = "VacancyPayQuoteTotals", description = "The engine's totals. `grandTotal` is the company's "
            + "bill with GST.")
    public record Totals(BigDecimal total, BigDecimal wages, BigDecimal addBack, BigDecimal workerStatutory,
                         BigDecimal companyStatutory, BigDecimal fund, BigDecimal wallet, BigDecimal companyCost,
                         BigDecimal fee, BigDecimal beforeGst, BigDecimal gst, BigDecimal grandTotal) {
    }

    /** What one overtime hour pays, on the Pay Structure's one Overtime base (read-only for the company). */
    @Schema(name = "VacancyPayQuoteOvertime", description = "What one overtime hour pays, on the Pay "
            + "Structure's one Overtime base (read-only for the company).")
    public record Overtime(UUID componentId, String name, BigDecimal perHour, BigDecimal multiplier,
                           String baseNames, int startsAfterHours) {
    }

    /**
     * "Paid per event, on top": what one event adds (one week-off day worked, one festival day worked, one overtime
     * hour …). {@code used = false} when this vacancy can't have the event (Week-off Work Pay without week-off days).
     */
    public record EventPay(UUID componentId, String name, String event, BigDecimal amount, String how,
                           boolean used, String note) {
    }

    /**
     * One value the quote used: the company's pick ({@code chosen = true}) or the Pay Structure's default or fixed
     * value. Publishing saves exactly these.
     */
    public record ValueUsed(UUID componentId, String name, BigDecimal value, String unitLabel,
                            Integer startsAfterHours, boolean chosen) {
    }

    /** One statutory category version the quote used. */
    @Schema(name = "VacancyPayQuoteStatutoryVersionUsed", description = "One statutory category version the "
            + "quote used.")
    public record StatutoryVersionUsed(UUID categoryId, String code, String name, UUID versionId,
                                       LocalDate effectiveFrom) {
    }

    /** What the quote assumed about the worker and the month, and the settings it read. */
    public record Assumptions(int daysInMonth, Integer workedShifts, BigDecimal units, int workerAge,
                              boolean esicEligible, BigDecimal employeePfAlreadyThisMonth, BigDecimal normalHours,
                              BigDecimal serviceFeePercent, BigDecimal gstPercent) {
    }
}
