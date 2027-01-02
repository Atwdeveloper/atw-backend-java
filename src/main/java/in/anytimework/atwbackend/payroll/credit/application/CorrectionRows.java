package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The statutory rows a correction's change is posted on, per original credit (plan §18 AS-20, AT-3): which rows have a
 * monthly wage ceiling, how much such a row takes in a month, the row's name for the ceiling's note, the rate row a
 * correction line names, and the category versions the correction credit records as the law it was priced under.
 *
 * <p><b>Why an interface.</b> The month rule, the AS-20 ceiling cut and the posting are written once (since plan §18
 * BC-10 in {@code CorrectionChangeCalculator} and {@code CorrectionCreditStore}, split out of
 * {@code PayrollCorrectionServiceImpl}), and both kinds of correction go through them: an attendance correction takes
 * its rows from the law the day is replayed under ({@link CreditReplayLoader.ReplayRules}: the law the day was last
 * priced under, plan §18 AT-7), the arrears of a late government notice from the notice's own rows (plan §18 AT-3). So
 * the two can never drift apart on the money rules.</p>
 */
interface CorrectionRows {

    /** The statutory rows with a monthly wage ceiling that apply to the original (today: Employee PF). */
    List<UUID> cappedRowIds(PayrollCredit original);

    /** The most a capped row takes in a month: {@code PayCalculator#monthlyCap} of the row's ceiling and rate. */
    BigDecimal monthlyCap(PayrollCredit original, UUID statutoryComponentId);

    /** The statutory row's name, e.g. {@code Employee PF}, for the ceiling's note. */
    String rowName(PayrollCredit original, UUID statutoryComponentId);

    /** The rate row a correction line on this statutory row names, or {@code null} when the law has none for it. */
    UUID rateIdOf(PayrollCredit original, UUID statutoryComponentId);

    /**
     * The statutory category versions the correction is priced under, saved in its snapshot: the day's next correction
     * and the next late notice's arrears read them as the versions the day was last priced under (plan §18 AT-1).
     */
    List<VacancyPayQuote.StatutoryVersionUsed> statutoryVersions(PayrollCredit original);
}
