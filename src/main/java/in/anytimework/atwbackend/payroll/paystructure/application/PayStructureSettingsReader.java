package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.domain.PayrollRate;
import in.anytimework.atwbackend.payroll.domain.PayrollRateRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.payroll.engine.BenefitPayout;
import in.anytimework.atwbackend.payroll.engine.PaySettings;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The ONE place the Pay Structure code reads settings (design D3): the legal limits the rule checker compares with,
 * and the engine settings the Activate sample and Try it run with, each as of a date.
 *
 * <p><b>Why it reads the repository and never {@code PayrollRateLookupService.getRateValue}:</b> that service throws
 * when a value is missing, and an exception that crosses a {@code @Transactional} proxy marks the caller's whole
 * transaction rollback-only, so catching it still ends in a 500 at commit (the bug fixed in commit 0309b4b). This
 * class asks {@link PayrollRateRepository} for an {@code Optional} instead and reports a missing value by its label
 * ({@code Normal working-day hours}, …). The callers turn that into an Activate block or a 422, never a 500.</p>
 *
 * <p>Settings that only arrive with step 1c (the Piece Rate minimum-wage top-up and the two Bonus &amp; EL payout
 * choices) are private starting values here, so the request can't override them and 1c has one place to replace.</p>
 */
@Component
public class PayStructureSettingsReader {

    /** Design D4: the example service-fee slab Try it uses when the request sends none. Never stored. */
    public static final BigDecimal DEFAULT_SERVICE_FEE_PERCENT = new BigDecimal("8");

    /** The note on every step-1c starting value (design D3). */
    public static final String STEP_1C_NOTE = "Payroll Settings arrive in step 1c: starting value used";

    // TODO(1c): plan §4.4 L527-531 - "Minimum-wage top-up for Piece Rate" starts Off. Read it from Payroll Settings
    //  once step 1c creates them.
    private static final boolean PIECE_RATE_TOP_UP = false;
    // TODO(1c): plan §4.4 L527-531 - "Bonus & EL payout, Salary" starts "Into the fund".
    private static final BenefitPayout SALARY_PAYOUT = BenefitPayout.INTO_FUND;
    // TODO(1c): plan §4.4 L527-531 - "Bonus & EL payout, Daily / Hourly / Piece" starts "With each credit".
    private static final BenefitPayout OTHER_PAYOUT = BenefitPayout.WITH_EACH_CREDIT;

    private static final String PIECE_RATE_TOP_UP_LABEL = "Minimum-wage top-up for Piece Rate";
    private static final String OTHER_PAYOUT_LABEL = "Bonus & EL payout, Daily / Hourly / Piece";
    private static final String SALARY_PAYOUT_LABEL = "Bonus & EL payout, Salary";

    private final PayrollRateRepository rates;

    public PayStructureSettingsReader(PayrollRateRepository rates) {
        this.rates = rates;
    }

    /**
     * The four legal limits the rule checker compares with, as of {@code date}. A limit with no value on that date is
     * {@code null}; {@link PayStructureRules#activationChecks} turns that into the {@code LEGAL_LIMIT_MISSING} block
     * only where it would compare against it (design D2).
     */
    public LegalLimits legalLimits(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return new LegalLimits(
                value(PayrollRateType.STATUTORY_MIN_BONUS_PERCENT, date).orElse(null),
                value(PayrollRateType.BONUS_BASE_CEILING, date).orElse(null),
                value(PayrollRateType.STATUTORY_MIN_OVERTIME_MULTIPLIER, date).orElse(null),
                value(PayrollRateType.STATUTORY_MIN_EL_DAYS_SALARY, date).orElse(null));
    }

    /**
     * Each legal limit with the date its value started and the next change already scheduled, for the form rules
     * (design D26). Order: Bonus legal minimum, Bonus base ceiling, Overtime legal minimum multiplier, EL floor
     * (Salary).
     */
    public List<LegalLimitDetail> legalLimitDetails(LocalDate date) {
        Objects.requireNonNull(date, "date");
        List<LegalLimitDetail> details = new ArrayList<>();
        details.add(detail(PayrollRateType.STATUTORY_MIN_BONUS_PERCENT, PayStructureTexts.BONUS_LEGAL_MINIMUM, "%", date));
        details.add(detail(PayrollRateType.BONUS_BASE_CEILING, PayStructureTexts.BONUS_BASE_CEILING, "₹", date));
        details.add(detail(PayrollRateType.STATUTORY_MIN_OVERTIME_MULTIPLIER,
                PayStructureTexts.OVERTIME_LEGAL_MINIMUM_MULTIPLIER, "×", date));
        details.add(detail(PayrollRateType.STATUTORY_MIN_EL_DAYS_SALARY, PayStructureTexts.EL_FLOOR_SALARY,
                "days a month", date));
        return List.copyOf(details);
    }

    /** The Bonus base ceiling on {@code date}, for the texts that print it (design D22); empty when not set. */
    public Optional<BigDecimal> bonusBaseCeiling(LocalDate date) {
        return value(PayrollRateType.BONUS_BASE_CEILING, Objects.requireNonNull(date, "date"));
    }

    /**
     * The engine settings as of {@code date} (design D3): {@code NORMAL_WORKING_DAY_HOURS}, {@code BONUS_BASE_CEILING}
     * and {@code GST_PERCENT} from {@code payroll_rate}, plus the step-1c starting values and the service fee.
     *
     * <p>When any of the three has no value on the date, {@link EngineSettings#settings()} is {@code null} and
     * {@link EngineSettings#missingLabels()} lists them in that order, so the caller can block or answer 422 with
     * {@code No value for “{label}” on {date}.}. A working-day length of 0 or less counts as missing too: the engine
     * divides by it, and such a value can't be used for anything.</p>
     *
     * @param serviceFeePercent the request's fee, or {@code null} for {@link #DEFAULT_SERVICE_FEE_PERCENT}
     */
    public EngineSettings engineSettings(LocalDate date, BigDecimal serviceFeePercent) {
        Objects.requireNonNull(date, "date");
        Optional<BigDecimal> hours = value(PayrollRateType.NORMAL_WORKING_DAY_HOURS, date)
                .filter(h -> h.signum() > 0);
        Optional<BigDecimal> ceiling = value(PayrollRateType.BONUS_BASE_CEILING, date);
        Optional<BigDecimal> gst = value(PayrollRateType.GST_PERCENT, date);
        List<String> missing = new ArrayList<>();
        if (hours.isEmpty()) {
            missing.add(PayStructureTexts.NORMAL_WORKING_DAY_HOURS);
        }
        if (ceiling.isEmpty()) {
            missing.add(PayStructureTexts.BONUS_BASE_CEILING);
        }
        if (gst.isEmpty()) {
            missing.add(PayStructureTexts.GST);
        }
        if (!missing.isEmpty()) {
            return new EngineSettings(null, missing);
        }
        BigDecimal fee = serviceFeePercent != null ? serviceFeePercent : DEFAULT_SERVICE_FEE_PERCENT;
        return new EngineSettings(new PaySettings(hours.get(), ceiling.get(), PIECE_RATE_TOP_UP, SALARY_PAYOUT,
                OTHER_PAYOUT, gst.get(), fee), List.of());
    }

    /**
     * The values Try it assumes and the request can't change (design D3, D4): the three step-1c starting values, then
     * the service fee as {@code Service fee {fee}% (billing, example slab)}.
     *
     * @param serviceFeePercent the fee used, or {@code null} for {@link #DEFAULT_SERVICE_FEE_PERCENT}
     */
    public List<Assumption> assumptions(BigDecimal serviceFeePercent) {
        BigDecimal fee = serviceFeePercent != null ? serviceFeePercent : DEFAULT_SERVICE_FEE_PERCENT;
        return List.of(
                new Assumption(PIECE_RATE_TOP_UP_LABEL, PIECE_RATE_TOP_UP ? "On" : "Off", STEP_1C_NOTE),
                new Assumption(OTHER_PAYOUT_LABEL, OTHER_PAYOUT.label(), STEP_1C_NOTE),
                new Assumption(SALARY_PAYOUT_LABEL, SALARY_PAYOUT.label(), STEP_1C_NOTE),
                new Assumption("Service fee " + PayText.fmtv(fee) + "% (billing, example slab)",
                        PayText.fmtv(fee) + "%", null));
    }

    private Optional<BigDecimal> value(PayrollRateType type, LocalDate date) {
        return rates.findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                type, ActiveStatus.ACTIVE, date).map(PayrollRate::getRateValue);
    }

    private LegalLimitDetail detail(PayrollRateType type, String label, String unit, LocalDate date) {
        Optional<PayrollRate> current = rates.findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                type, ActiveStatus.ACTIVE, date);
        Optional<PayrollRate> next = rates.findFirstByRateTypeAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                type, ActiveStatus.ACTIVE, date);
        return new LegalLimitDetail(type.name(), label, unit,
                current.map(PayrollRate::getRateValue).orElse(null),
                current.map(PayrollRate::getEffectiveFrom).orElse(null),
                next.map(PayrollRate::getRateValue).orElse(null),
                next.map(PayrollRate::getEffectiveFrom).orElse(null));
    }

    /**
     * The engine settings on a date, or what is missing.
     *
     * @param settings      ready for {@code PayInput}; {@code null} when something is missing
     * @param missingLabels the labels with no value on the date (design D3), e.g. {@code Normal working-day hours}
     */
    public record EngineSettings(PaySettings settings, List<String> missingLabels) {

        public EngineSettings {
            missingLabels = missingLabels == null ? List.of() : List.copyOf(missingLabels);
            if (settings == null && missingLabels.isEmpty()) {
                throw new IllegalArgumentException("Either the settings or the missing labels are needed");
            }
        }

        /** Whether every setting has a value, so the engine can run. */
        public boolean complete() {
            return missingLabels.isEmpty();
        }
    }

    /**
     * One legal limit for the form rules.
     *
     * @param key               the {@code payroll_rate} type, e.g. {@code STATUTORY_MIN_BONUS_PERCENT}
     * @param label             plan §4.4's label, e.g. {@code Bonus legal minimum}
     * @param unit              {@code %}, {@code ₹}, {@code ×} or {@code days a month}
     * @param value             the value on the date, or {@code null} when none
     * @param effectiveFrom     when that value started, or {@code null}
     * @param nextValue         the next scheduled value, or {@code null} when no change is scheduled
     * @param nextEffectiveFrom when the next value starts, or {@code null}
     */
    public record LegalLimitDetail(String key, String label, String unit, BigDecimal value, LocalDate effectiveFrom,
                                   BigDecimal nextValue, LocalDate nextEffectiveFrom) {
    }

    /**
     * A value Try it uses that the request can't change.
     *
     * @param label e.g. {@code Bonus & EL payout, Salary}
     * @param value e.g. {@code Into the fund}
     * @param note  {@link #STEP_1C_NOTE} for the step-1c starting values; {@code null} for the service fee
     */
    public record Assumption(String label, String value, String note) {
    }
}
