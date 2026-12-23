package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Month;
import java.util.Objects;

/**
 * Who a statutory category applies to, decided once per period (plan §4.2 category rules, Example 7). ESIC's rule is
 * "wages up to ₹21,000 a month", decided at the start of each half-year (1 April – 30 September, 1 October – 31 March):
 * the decision holds for the whole period, even if the wages change in it, and the next period decides again.
 *
 * <p>Pure: the caller saves each decision ({@code statutory_eligibility}, step 1f) and passes the categories the worker
 * is not eligible for to the engine ({@link PayInput.Credit#notEligibleCategoryIds()}). Which wage figure is the basis
 * for Daily and Hourly workers is CA list item 3, so the caller chooses {@code basis}.</p>
 */
public final class StatutoryEligibility {

    private StatutoryEligibility() {
    }

    /** One eligibility period, both days included. */
    public record EligibilityWindow(LocalDate start, LocalDate end) {

        public EligibilityWindow {
            Objects.requireNonNull(start, "start");
            Objects.requireNonNull(end, "end");
        }

        /** Whether {@code date} falls in this period. */
        public boolean contains(LocalDate date) {
            return !date.isBefore(start) && !date.isAfter(end);
        }
    }

    /**
     * The period {@code date} falls in: its calendar month for {@link EligibilityPeriod#MONTH}; 1 April – 30 September
     * or 1 October – 31 March for {@link EligibilityPeriod#HALF_YEAR} (ESIC's contribution periods).
     */
    public static EligibilityWindow periodOf(EligibilityPeriod period, LocalDate date) {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(date, "date");
        return switch (period) {
            case MONTH -> new EligibilityWindow(date.withDayOfMonth(1), date.withDayOfMonth(date.lengthOfMonth()));
            case HALF_YEAR -> {
                int month = date.getMonthValue();
                if (month >= Month.APRIL.getValue() && month <= Month.SEPTEMBER.getValue()) {
                    yield new EligibilityWindow(LocalDate.of(date.getYear(), Month.APRIL, 1),
                            LocalDate.of(date.getYear(), Month.SEPTEMBER, 30));
                }
                int startYear = month >= Month.OCTOBER.getValue() ? date.getYear() : date.getYear() - 1;
                yield new EligibilityWindow(LocalDate.of(startYear, Month.OCTOBER, 1),
                        LocalDate.of(startYear + 1, Month.MARCH, 31));
            }
        };
    }

    /**
     * Whether the worker is eligible for a period: always under {@link EligibilityRule#EVERYONE}; under
     * {@link EligibilityRule#WAGE_LIMIT} when {@code basis} is up to {@code wageLimit} (both included: "wages up to
     * ₹21,000").
     *
     * @param wageLimit the version's wage limit (required for {@code WAGE_LIMIT})
     * @param basis     the worker's monthly wage figure at the start of the period (required for {@code WAGE_LIMIT})
     */
    public static boolean eligible(EligibilityRule rule, BigDecimal wageLimit, BigDecimal basis) {
        Objects.requireNonNull(rule, "rule");
        if (rule == EligibilityRule.EVERYONE) {
            return true;
        }
        Objects.requireNonNull(wageLimit, "wageLimit");
        Objects.requireNonNull(basis, "basis");
        return basis.compareTo(wageLimit) <= 0;
    }
}
