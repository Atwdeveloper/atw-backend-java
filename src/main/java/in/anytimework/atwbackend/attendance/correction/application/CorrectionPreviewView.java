package in.anytimework.atwbackend.attendance.correction.application;

import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.ReleasedPayGuard;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * What correcting a credited day would do (payroll redesign step 2a-2, plan §18 AS-44, AS-55, AS-56): the day before and
 * after, payroll's preview of the pay difference, and whether the maker's submit would approve it at once. The maker
 * reviews it before submitting, and the checker reviews a fresh one before approving; each sends back its
 * {@code fingerprint}, so nothing is posted that changed since it was reviewed.
 *
 * @param assignmentId   the assignment (the vacancy application)
 * @param date           the corrected day
 * @param dayAgeDays     whole days from {@code date} to today, in the business zone (IST)
 * @param prior          the day's facts now: its status, times, the Piece Rate units it pays and the overtime minutes it
 *                       pays (none for a day not worked)
 * @param corrected      the day's facts once corrected, with the status worked out (an absence is excused when leave
 *                       covers the day; a week-off date becomes an unworked week-off, AS-52) and the units and overtime
 *                       minutes it would pay
 * @param corrections    payroll's corrections, one per credit of the day whose amounts change, with every field
 *                       payroll gives (earning and statutory lines included)
 * @param newCreditTypes credit types the corrected day needs that it has no credit of yet (for example
 *                       {@code OVERTIME}): a correction never makes them; normal crediting does after the approval
 *                       (AS-33)
 * @param notCorrected   why a credit of the day is left as it is, in words (a forfeited trial day, AS-54)
 * @param grossChange    the sum of the corrections' gross changes (6 decimals, either sign)
 * @param netChange      the sum of the corrections' net changes (6 decimals, either sign)
 * @param fingerprint    what would be posted, as 64 lower-case hexadecimal characters: send it back with the submit
 *                       (the maker) or the approval (the checker)
 * @param paidInMonths   the distinct payroll months the corrections are paid in, earliest first
 * @param selfApproval   whether the maker's submit would approve it at once, and if not why it waits (AS-55)
 * @param balanceImpact  what the correction does to the money the worker can withdraw (wallet slice 3); {@code null}
 *                       when it doesn't lower pay already released
 */
public record CorrectionPreviewView(UUID assignmentId, LocalDate date, long dayAgeDays, CorrectionFacts prior,
                                    CorrectionFacts corrected, List<CorrectionPreview.CreditCorrection> corrections,
                                    List<String> newCreditTypes, List<String> notCorrected, BigDecimal grossChange,
                                    BigDecimal netChange, String fingerprint, List<YearMonth> paidInMonths,
                                    SelfApproval selfApproval, ReleasedPayGuard.BalanceImpact balanceImpact) {

    public CorrectionPreviewView {
        corrections = List.copyOf(corrections);
        newCreditTypes = List.copyOf(newCreditTypes);
        notCorrected = List.copyOf(notCorrected);
        paidInMonths = List.copyOf(paidInMonths);
    }

    /**
     * Whether the maker's submit approves the correction at once (plan §18 AS-55: no other admin holds the approve
     * permission, the gross change is at most {@link AttendanceCorrectionService#SELF_APPROVAL_LIMIT} - and so is the
     * day's self-approved change in all, with its earlier self-approved corrections - and nothing new becomes payable),
     * and if not, why it waits for a second person.
     *
     * @param willSelfApprove whether it is approved at the submit
     * @param waitsBecause    why it waits; {@code null} when it self-approves (and on a checker's preview, which the
     *                        checker approves)
     */
    public record SelfApproval(boolean willSelfApprove, String waitsBecause) {
    }
}
