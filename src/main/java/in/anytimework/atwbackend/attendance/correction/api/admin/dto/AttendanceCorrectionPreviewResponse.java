package in.anytimework.atwbackend.attendance.correction.api.admin.dto;

import in.anytimework.atwbackend.attendance.correction.application.CorrectionPreviewView;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.ReleasedPayGuard;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * What correcting a credited day would do (payroll redesign step 2a-2, plan §18 AS-44, AS-55, AS-56): the maker's
 * preview before submitting, or the checker's fresh one before approving. Money is kept to 6 decimals, as payroll
 * stores it, and is signed: a negative change takes money back.
 */
@Schema(description = "What correcting a day already credited to payroll would do: the day before and after, the pay "
        + "difference payroll would post, and the fingerprint to submit (maker) or approve (checker) with.")
public record AttendanceCorrectionPreviewResponse(
        UUID assignmentId,
        LocalDate date,
        @Schema(description = "How old the day is: whole days from its date to today (India time).") long dayAgeDays,
        @Schema(description = "The day as it is now; units and overtime minutes are the ones it pays.")
        FactsResponse prior,
        @Schema(description = "The day once corrected, with its status worked out; units and overtime minutes are the "
                + "ones it would pay.")
        FactsResponse corrected,
        @Schema(description = "One entry per credit of the day whose amounts change; empty when no pay changes.")
        List<CreditCorrectionResponse> corrections,
        @Schema(description = "Credit types the corrected day needs that it has no credit of yet (for example "
                + "OVERTIME). The correction doesn't make them: normal crediting does after the approval, so they "
                + "aren't in the amounts above.")
        List<String> newCreditTypes,
        @Schema(description = "Why a credit of the day is left as it is, in words (for example a day forfeited when an "
                + "unpaid trial wasn't passed).")
        List<String> notCorrected,
        @Schema(description = "The total change in gross pay (6 decimals; either sign).") BigDecimal grossChange,
        @Schema(description = "The total change in net pay (6 decimals; either sign).") BigDecimal netChange,
        @Schema(description = "What would be posted, as 64 lower-case hexadecimal characters: send it with the submit "
                + "(maker) or the approval (checker). When the amounts change in between, that call answers 409.")
        String fingerprint,
        @Schema(description = "The payroll months the corrections are paid in, earliest first.", example = "[\"2026-12\"]")
        List<YearMonth> paidInMonths,
        @Schema(description = "Whether submitting approves the correction at once, and if not, why it waits.")
        SelfApprovalResponse selfApproval,
        @Schema(nullable = true, description = "What the correction does to the money the worker can withdraw (their "
                + "wallet's Available). Left out (null) when it doesn't lower pay already released. When blocked is "
                + "true, posting it is refused with 422 CORRECTION_MAKES_BALANCE_NEGATIVE.")
        BalanceImpactResponse balanceImpact
) {

    public static AttendanceCorrectionPreviewResponse from(CorrectionPreviewView v) {
        return new AttendanceCorrectionPreviewResponse(v.assignmentId(), v.date(), v.dayAgeDays(),
                FactsResponse.from(v.prior()), FactsResponse.from(v.corrected()),
                v.corrections().stream().map(CreditCorrectionResponse::from).toList(), v.newCreditTypes(),
                v.notCorrected(), v.grossChange(), v.netChange(), v.fingerprint(), v.paidInMonths(),
                new SelfApprovalResponse(v.selfApproval().willSelfApprove(), v.selfApproval().waitsBecause()),
                BalanceImpactResponse.from(v.balanceImpact()));
    }

    @Schema(description = "What a correction that lowers pay already released does to the worker's wallet balance "
            + "(wallet v1). Amounts in rupees, 2 decimals.")
    public record BalanceImpactResponse(
            @Schema(description = "What the worker can withdraw now (their wallet's Available); can already be below "
                    + "zero.", example = "300.00")
            BigDecimal availableNow,
            @Schema(description = "availableAfter - availableNow: below zero.", example = "-500.00") BigDecimal change,
            @Schema(description = "What the worker could withdraw once the correction is posted.", example = "-200.00")
            BigDecimal availableAfter,
            @Schema(description = "Whether posting it is refused (422 CORRECTION_MAKES_BALANCE_NEGATIVE): it lowers "
                    + "the balance and leaves it below zero.")
            boolean blocked,
            @Schema(description = "What to show, in words.") String message
    ) {

        static BalanceImpactResponse from(ReleasedPayGuard.BalanceImpact impact) {
            return impact == null ? null : new BalanceImpactResponse(impact.availableNow(), impact.change(),
                    impact.availableAfter(), impact.blocked(), impact.message());
        }
    }

    @Schema(description = "A day's facts: before the correction, or after it.")
    public record FactsResponse(
            @Schema(description = "PRESENT for a worked day; ABSENT_EXCUSED, ABSENT_UNEXCUSED or WEEK_OFF (an unworked "
                    + "week-off) for a day not worked.")
            AttendanceStatus status,
            @Schema(nullable = true, description = "Left out for a day not worked.") Instant checkInAt,
            @Schema(nullable = true, description = "Left out for a day not worked.") Instant checkOutAt,
            @Schema(nullable = true, description = "PIECE_RATE only: the units the day pays; left out otherwise.")
            BigDecimal units,
            @Schema(nullable = true, description = "The overtime minutes the day pays (0 for none); left out for a day "
                    + "not worked or a vacancy without overtime.")
            Integer overtimeMinutes,
            @Schema(description = "Prior facts: whether the day is an absence. Corrected facts: whether it becomes a "
                    + "day not worked.")
            boolean absent
    ) {

        static FactsResponse from(CorrectionFacts f) {
            return new FactsResponse(f.status(), f.checkInAt(), f.checkOutAt(), f.units(), f.overtimeMinutes(),
                    f.absent());
        }
    }

    @Schema(description = "The change to one credit of the day: the CORRECTION credit approving would post.")
    public record CreditCorrectionResponse(
            @Schema(description = "The credit corrected.") UUID originalCreditId,
            @Schema(description = "Its type, for example DAY, SALARY_DAY or OVERTIME.") String creditType,
            @Schema(description = "The month the correction is paid in: the credit's own month while it isn't "
                    + "released, else the first later month that isn't.", example = "2026-12")
            YearMonth payrollMonth,
            @Schema(description = "How the correction starts: HELD, PENDING or RELEASED.") String status,
            @Schema(nullable = true, description = "AT_ONCE or EXIT when RELEASED; left out otherwise.")
            String releaseKind,
            @Schema(description = "The change in gross pay (6 decimals; either sign).") BigDecimal grossChange,
            @Schema(description = "The change in the worker's statutory deductions.") BigDecimal workerStatutoryChange,
            @Schema(description = "The change in the company's statutory contributions.")
            BigDecimal companyStatutoryChange,
            @Schema(description = "The change in what goes into the Benefit funds.") BigDecimal fundChange,
            @Schema(description = "The change in the minimum-wage top-up.") BigDecimal minWageTopUpChange,
            @Schema(description = "The change in net pay: gross change - worker statutory change - fund change.")
            BigDecimal netChange,
            @Schema(description = "The earning changes, one per component that changes.")
            List<EarningChangeResponse> earnings,
            @Schema(description = "The statutory changes, one per row that changes.")
            List<StatutoryLineChangeResponse> statutory,
            @Schema(description = "What staff should know, in words (a ceiling cut, say).") List<String> warnings
    ) {

        static CreditCorrectionResponse from(CorrectionPreview.CreditCorrection c) {
            return new CreditCorrectionResponse(c.originalCreditId(), c.creditType(), c.payrollMonth(), c.status(),
                    c.releaseKind(), c.grossChange(), c.workerStatutoryChange(), c.companyStatutoryChange(),
                    c.fundChange(), c.minWageTopUpChange(), c.netChange(),
                    c.earnings().stream().map(EarningChangeResponse::from).toList(),
                    c.statutory().stream().map(StatutoryLineChangeResponse::from).toList(), c.warnings());
        }
    }

    @Schema(description = "The change on one earning component.")
    public record EarningChangeResponse(
            UUID payComponentId,
            @Schema(description = "Whether it is the on-top Extra Pay part of an Included benefit.")
            boolean extraPayPart,
            @Schema(description = "The change (either sign, never 0).") BigDecimal amount
    ) {

        static EarningChangeResponse from(CorrectionPreview.EarningChange e) {
            return new EarningChangeResponse(e.payComponentId(), e.extraPayPart(), e.amount());
        }
    }

    /**
     * The change on one statutory row. Named apart from the statutory admin API's {@code StatutoryChangeResponse}:
     * springdoc names a schema by its simple class name, so two records of one name would share one schema.
     */
    @Schema(description = "The change on one statutory row.")
    public record StatutoryLineChangeResponse(
            UUID statutoryComponentId,
            @Schema(description = "WORKER or COMPANY.") String paidBy,
            @Schema(description = "The change in the wages the row is worked out on.") BigDecimal baseChange,
            @Schema(description = "The change posted: an increase may be cut by the row's monthly wage ceiling.")
            BigDecimal amountChange,
            @Schema(description = "The part of an increase the ceiling cut (0 or more); never collected later.")
            BigDecimal notDeducted
    ) {

        static StatutoryLineChangeResponse from(CorrectionPreview.StatutoryChange s) {
            return new StatutoryLineChangeResponse(s.statutoryComponentId(), s.paidBy(), s.baseChange(), s.amountChange(),
                    s.notDeducted());
        }
    }

    @Schema(description = "Whether submitting approves the correction at once (no other admin holds the approve "
            + "permission, the gross change is at most ₹5,000 either way - and so is the day's self-approved change "
            + "in all, with its earlier self-approved corrections - and nothing new becomes payable).")
    public record SelfApprovalResponse(
            boolean willSelfApprove,
            @Schema(nullable = true, description = "Why it waits for a second admin; left out when it self-approves "
                    + "and on a checker's preview.")
            String waitsBecause
    ) {
    }
}
