package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayTermsServiceImpl;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * What a minimum wage change does to the running vacancies' money per day (payroll redesign step 2d, owner decision Q4
 * of 26 Dec 2026, "exact where cheap"): the pay engine quotes each affected vacancy twice, with the old and with the
 * new minimum wage, the way its cost box quotes it ({@link VacancyPayTermsServiceImpl#quoteLockedOn}), and the two
 * quotes are compared. The minimum wage preview shows the result; nothing is saved.
 *
 * <p><b>The quote date</b> is the later of the change's date and today: a future change is quoted on its own date, a
 * late government notice on today (the days it already covers are the "already credited" part, settled by hand). When
 * a later ACTIVE rate already starts on or before that date, this rate no longer changes any running vacancy's cost,
 * so nothing is quoted.</p>
 *
 * <p><b>What is counted.</b> A vacancy is below the new minimum wage when its new quote fails the publish check
 * (§6.3). Its change per day is the new quote minus the old one (a Salary quote covers a month, so it is divided by
 * the quote's days in the month; the other types' quotes are one shift), times its workers assigned today. The
 * company bill is the quote's grand total (with GST), the workers' wages are its wages. The changes are added up over
 * the quoted vacancies and rounded to 2 decimals (HALF_UP) at the end.</p>
 *
 * <p><b>What is left out</b>, counted in {@code vacanciesNotQuoted} with a note for each reason, so the quoted and the
 * not quoted always add up to the affected vacancies: a vacancy that ended before the quote date (a late notice reaches
 * every vacancy running on its own date, and one that has ended since has no day from the quote date on: its cost per
 * day doesn't change, and its workers are not counted), Piece Rate while its minimum-wage top-up switch is Off on the
 * quote date (it gets no top-up; its low days go on the below-minimum-wage list instead), every vacancy after the first
 * {@value #MAX_QUOTED} by code among the rest (each one costs two engine runs), and a vacancy whose quote is refused (a
 * {@link BusinessRuleException}: no pay terms on that date, a setting with no value then, …). With no minimum wage in
 * force before, the vacancies below are still counted but no change per day is worked out. Both money figures are
 * {@code null} exactly when no change per day is worked out: no rate before, or a later rate in force on the quote
 * date.</p>
 */
@Component
public class MinimumWageMoneyEstimator {

    /** The most vacancies one estimate quotes (two engine runs each); the rest are counted as not quoted. */
    static final int MAX_QUOTED = 200;

    /** Why a Piece Rate vacancy is not quoted while its minimum-wage top-up switch is Off. */
    static final String PIECE_RATE_NO_TOP_UP = "Piece Rate gets no top-up while its switch is Off: such days go on the"
            + " below-minimum-wage list instead.";

    private static final Logger log = LoggerFactory.getLogger(MinimumWageMoneyEstimator.class);
    private static final String ON = "ON";
    private static final Comparator<RunningVacancy> BY_CODE = Comparator.comparing(RunningVacancy::vacancyCode,
            Comparator.nullsLast(Comparator.<String>naturalOrder()));

    private final RunningVacancyLookup runningVacancies;
    /**
     * The quotes. Looked up when first needed rather than injected: the statutory service fills its preview's impact
     * through {@code ChangeImpactService}, which calls this estimator, and the pay-terms service reads the law through
     * the statutory service, so injecting it here would close a cycle of constructor dependencies.
     */
    private final ObjectProvider<VacancyPayTermsServiceImpl> payTerms;
    private final PayrollSettingReader settings;
    private final MinimumWageRateLookupService minimumWages;
    private final Clock clock;

    public MinimumWageMoneyEstimator(RunningVacancyLookup runningVacancies,
                                     ObjectProvider<VacancyPayTermsServiceImpl> payTerms,
                                     PayrollSettingReader settings, MinimumWageRateLookupService minimumWages,
                                     Clock clock) {
        this.runningVacancies = runningVacancies;
        this.payTerms = payTerms;
        this.settings = settings;
        this.minimumWages = minimumWages;
        this.clock = clock;
    }

    /**
     * The money per day of the (state, skill category) pair's minimum wage changing from {@code rateBefore} to
     * {@code rateAfter} on {@code effectiveFrom}, for {@code affected}: the running vacancies of that pair
     * ({@code ChangeImpactService.minimumWage}).
     *
     * @param rateBefore the rate in force on {@code effectiveFrom} until now (for a late notice replacing a rate, the
     *                   replaced rate); {@code null} when none was
     * @param rateAfter  the new minimum daily wage
     */
    @Transactional(readOnly = true)
    public ChangeImpactView.MinimumWageMoney estimate(List<RunningVacancy> affected, UUID stateId,
                                                      UUID skillCategoryId, LocalDate effectiveFrom,
                                                      BigDecimal rateBefore, BigDecimal rateAfter) {
        Objects.requireNonNull(affected, "affected");
        Objects.requireNonNull(stateId, "stateId");
        Objects.requireNonNull(skillCategoryId, "skillCategoryId");
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        Objects.requireNonNull(rateAfter, "rateAfter");
        LocalDate today = LocalDate.now(clock);
        LocalDate asOf = effectiveFrom.isAfter(today) ? effectiveFrom : today;
        List<RunningVacancy> byCode = affected.stream().sorted(BY_CODE).toList();

        Optional<LocalDate> later = minimumWages.nextActiveFrom(stateId, skillCategoryId, effectiveFrom);
        if (later.isPresent() && !later.get().isAfter(asOf)) {
            return new ChangeImpactView.MinimumWageMoney(0, 0, null, null, 0, byCode.size(), List.of(
                    "A later minimum wage already starts on " + PayText.date(later.get()) + ": this rate counts only"
                    + " for the days before it, so it changes no running vacancy's cost from " + PayText.date(asOf)
                    + " and no money is worked out."));
        }

        // A late notice reaches the vacancies running on its date, some of which have ended since: one that ended
        // before the quote date has no day from it on, so its cost per day doesn't change. Left out before anything
        // is read.
        List<RunningVacancy> stillRunning = new ArrayList<>();
        int ended = 0;
        for (RunningVacancy v : byCode) {
            if (v.endDate() != null && v.endDate().isBefore(asOf)) {
                ended++;
            } else {
                stillRunning.add(v);
            }
        }
        boolean pieceRateTopUpOff = stillRunning.stream()
                .anyMatch(v -> v.vacancyType() == PayStructureType.PIECE_RATE)
                && settings.choice(PayrollSettingKey.PIECE_RATE_MIN_WAGE_TOP_UP, asOf)
                        .map(token -> !ON.equals(token)).orElse(false);
        List<RunningVacancy> candidates = new ArrayList<>();
        int pieceRateSkipped = 0;
        for (RunningVacancy v : stillRunning) {
            if (pieceRateTopUpOff && v.vacancyType() == PayStructureType.PIECE_RATE) {
                pieceRateSkipped++;
            } else {
                candidates.add(v);
            }
        }
        List<RunningVacancy> quoting = candidates.subList(0, Math.min(candidates.size(), MAX_QUOTED));
        int leftOut = candidates.size() - quoting.size();
        if (leftOut > 0) {
            log.info("Minimum wage money estimate: quoting the first {} vacancies by code, {} more left out",
                    MAX_QUOTED, leftOut);
        }
        Tally tally = quoteEach(quoting, asOf, rateBefore, rateAfter);

        List<String> notes = new ArrayList<>();
        if (ended > 0) {
            notes.add(count(ended, "vacancy", "vacancies") + " ended before " + PayText.date(asOf)
                    + ": no change per day.");
        }
        if (pieceRateSkipped > 0) {
            notes.add(count(pieceRateSkipped, "Piece Rate vacancy is", "Piece Rate vacancies are") + " not quoted. "
                    + PIECE_RATE_NO_TOP_UP);
        }
        if (leftOut > 0) {
            notes.add("Only the first " + MAX_QUOTED + " vacancies by vacancy code are quoted; "
                    + count(leftOut, "more is", "more are") + " not.");
        }
        if (tally.missing > 0) {
            notes.add(count(tally.missing, "vacancy was", "vacancies were") + " not found any more, so "
                    + (tally.missing == 1 ? "it is" : "they are") + " not quoted.");
        }
        if (tally.refused > 0) {
            notes.add(count(tally.refused, "vacancy", "vacancies") + " could not be quoted and "
                    + (tally.refused == 1 ? "is" : "are") + " left out of the figures. "
                    + (tally.refused == 1 ? "" : "The first: ") + tally.firstRefusal);
        }
        if (rateBefore == null) {
            notes.add("No minimum wage was in force before on " + PayText.date(effectiveFrom) + ", so no change per"
                    + " day is worked out; the vacancies below the new rate are still counted.");
        } else if (tally.quoted > 0) {
            notes.add("Per day: each quoted vacancy's cost quote on " + PayText.date(asOf) + " with the new minimum"
                    + " wage minus the quote with the old one, times the workers assigned to it today (a Salary quote"
                    + " is for a month, so it is divided by the quote's days in the month). The company bill includes"
                    + " GST.");
        }
        boolean workedOut = rateBefore != null;
        return new ChangeImpactView.MinimumWageMoney(tally.below, tally.workersBelow,
                workedOut ? money(tally.bill) : null, workedOut ? money(tally.wages) : null, tally.quoted,
                byCode.size() - tally.quoted, List.copyOf(notes));
    }

    /**
     * Quotes each vacancy on {@code asOf} with the new rate and, when there was one, the old rate, and adds up what the
     * quotes say. Facts are read for all of them at once; a vacancy whose facts are gone or whose quote is refused is
     * counted, not quoted.
     */
    private Tally quoteEach(List<RunningVacancy> vacancies, LocalDate asOf, BigDecimal rateBefore,
                            BigDecimal rateAfter) {
        Tally tally = new Tally();
        if (vacancies.isEmpty()) {
            return tally;
        }
        Map<UUID, VacancyPayFacts> facts = runningVacancies.payFacts(
                vacancies.stream().map(RunningVacancy::vacancyId).toList());
        VacancyPayTermsServiceImpl quoter = payTerms.getObject();
        for (RunningVacancy v : vacancies) {
            VacancyPayFacts vacancyFacts = facts.get(v.vacancyId());
            if (vacancyFacts == null) {
                tally.missing++;
                continue;
            }
            VacancyPayQuote after;
            VacancyPayQuote before;
            try {
                after = quoter.quoteLockedOn(v.vacancyId(), vacancyFacts, asOf, rateAfter);
                before = rateBefore == null ? null
                        : quoter.quoteLockedOn(v.vacancyId(), vacancyFacts, asOf, rateBefore);
            } catch (BusinessRuleException e) {
                tally.refused++;
                if (tally.firstRefusal == null) {
                    tally.firstRefusal = v.vacancyCode() + ": " + e.getMessage();
                }
                log.debug("Minimum wage money estimate: vacancy {} not quoted on {}: {}", v.vacancyCode(), asOf,
                        e.getMessage());
                continue;
            }
            tally.quoted++;
            int workers = v.activeWorkerIds().size();
            if (after.minimumWage().applies() && !after.minimumWage().passed()) {
                tally.below++;
                tally.workersBelow += workers;
            }
            if (before != null) {
                BigDecimal quotedDays = vacancyFacts.vacancyType() == PayStructureType.SALARY
                        ? BigDecimal.valueOf(after.assumptions().daysInMonth()) : BigDecimal.ONE;
                BigDecimal times = BigDecimal.valueOf(workers);
                tally.bill = tally.bill.add(perDay(after.totals().grandTotal(), before.totals().grandTotal(),
                        quotedDays, times));
                tally.wages = tally.wages.add(perDay(after.totals().wages(), before.totals().wages(), quotedDays,
                        times));
            }
        }
        return tally;
    }

    /** The change from {@code before} to {@code after} for one of the quote's {@code quotedDays}, times the workers. */
    private static BigDecimal perDay(BigDecimal after, BigDecimal before, BigDecimal quotedDays, BigDecimal workers) {
        return after.subtract(before).divide(quotedDays, PayCalculator.MC).multiply(workers, PayCalculator.MC);
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    /** {@code 1 vacancy}, {@code 3 vacancies}. */
    private static String count(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    /** What the quotes added up to: counts, the first refusal, and the unrounded changes per day. */
    private static final class Tally {
        private int quoted;
        private int below;
        private int workersBelow;
        private int missing;
        private int refused;
        private String firstRefusal;
        private BigDecimal bill = BigDecimal.ZERO;
        private BigDecimal wages = BigDecimal.ZERO;
    }
}
