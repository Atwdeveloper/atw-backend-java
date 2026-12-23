package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.BenefitPayout;
import in.anytimework.atwbackend.payroll.engine.PaySettings;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingValues;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The ONE place the Pay Structure code reads settings (design D3): the legal limits the rule checker compares with,
 * the engine settings the Activate sample and Try it run with, and the check-out limits vacancy publish compares
 * overtime's "starts after" hours with (plan §18 AO-Q2), each as of a date.
 *
 * <p><b>Why it uses {@link PayrollSettingReader} and never {@code PayrollSettingLookup}:</b> the lookup throws when a
 * value is missing, and an exception that crosses a {@code @Transactional} proxy marks the caller's whole transaction
 * rollback-only, so catching it still ends in a 500 at commit (the bug fixed in commit 0309b4b). The reader answers
 * with an {@code Optional} instead, and this class reports a missing value by its label ({@code Normal working-day
 * hours}, …). The callers turn that into an Activate block or a 422, never a 500.</p>
 *
 * <p>Since step 1c every value comes from Payroll Settings, including the Piece Rate minimum-wage top-up and the two
 * Bonus &amp; EL payout choices that were fixed starting values in 1b. The request still can't override them; Try it
 * lists them as assumptions with the date they were read for.</p>
 */
@Component
public class PayStructureSettingsReader {

    /** Design D4: the example service-fee slab Try it uses when the request sends none. Never stored. */
    public static final BigDecimal DEFAULT_SERVICE_FEE_PERCENT = new BigDecimal("8");

    /** The Payroll Settings Try it assumes and the request can't change, in the order they are listed. */
    private static final List<PayrollSettingKey> ASSUMED = List.of(PayrollSettingKey.PIECE_RATE_MIN_WAGE_TOP_UP,
            PayrollSettingKey.BONUS_EL_PAYOUT_OTHER, PayrollSettingKey.BONUS_EL_PAYOUT_SALARY);

    private final PayrollSettingReader settings;

    public PayStructureSettingsReader(PayrollSettingReader settings) {
        this.settings = settings;
    }

    /** The note on each Payroll Settings assumption: {@code Payroll Settings on 21-Dec-2026}. */
    public static String settingsNote(LocalDate date) {
        return "Payroll Settings on " + PayText.date(date);
    }

    /**
     * The four legal limits the rule checker compares with, as of {@code date}. A limit with no value on that date is
     * {@code null}; {@link PayStructureRules#activationChecks} turns that into the {@code LEGAL_LIMIT_MISSING} block
     * only where it would compare against it (design D2).
     */
    public LegalLimits legalLimits(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return new LegalLimits(
                value(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT, date).orElse(null),
                value(PayrollSettingKey.BONUS_BASE_CEILING, date).orElse(null),
                value(PayrollSettingKey.STATUTORY_MIN_OVERTIME_MULTIPLIER, date).orElse(null),
                value(PayrollSettingKey.STATUTORY_MIN_EL_DAYS_SALARY, date).orElse(null));
    }

    /**
     * The forgotten check-out cut-off and the earliest check-in as of {@code date}, for the vacancy quote's check that
     * overtime can be recorded before a check-out closes (plan §18 AO-Q2). A setting with no value on that date is
     * {@code null}, which the quote shows as a {@code No value for …} block. Both are whole hours, read as attendance
     * reads them.
     */
    public CheckOutLimits checkOutLimits(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return new CheckOutLimits(
                value(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, date).map(BigDecimal::intValue).orElse(null),
                value(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, date).map(BigDecimal::intValue).orElse(null));
    }

    /**
     * Each legal limit with the date its value started and the next change already scheduled, for the form rules
     * (design D26). Order: Bonus legal minimum, Bonus base ceiling, Overtime legal minimum multiplier, EL floor
     * (Salary).
     */
    public List<LegalLimitDetail> legalLimitDetails(LocalDate date) {
        Objects.requireNonNull(date, "date");
        List<LegalLimitDetail> details = new ArrayList<>();
        details.add(detail(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT, PayStructureTexts.BONUS_LEGAL_MINIMUM, "%", date));
        details.add(detail(PayrollSettingKey.BONUS_BASE_CEILING, PayStructureTexts.BONUS_BASE_CEILING, "₹", date));
        details.add(detail(PayrollSettingKey.STATUTORY_MIN_OVERTIME_MULTIPLIER,
                PayStructureTexts.OVERTIME_LEGAL_MINIMUM_MULTIPLIER, "×", date));
        details.add(detail(PayrollSettingKey.STATUTORY_MIN_EL_DAYS_SALARY, PayStructureTexts.EL_FLOOR_SALARY,
                "days a month", date));
        return List.copyOf(details);
    }

    /** The Bonus base ceiling on {@code date}, for the texts that print it (design D22); empty when not set. */
    public Optional<BigDecimal> bonusBaseCeiling(LocalDate date) {
        return value(PayrollSettingKey.BONUS_BASE_CEILING, Objects.requireNonNull(date, "date"));
    }

    /**
     * The engine settings as of {@code date} (design D3), all from Payroll Settings: {@code NORMAL_WORKING_DAY_HOURS},
     * {@code BONUS_BASE_CEILING}, {@code GST_PERCENT}, the Piece Rate minimum-wage top-up and the two Bonus &amp; EL
     * payout choices; plus the service fee.
     *
     * <p>When any of the six has no value on the date, {@link EngineSettings#settings()} is {@code null} and
     * {@link EngineSettings#missingLabels()} lists them in that order, so the caller can block or answer 422 with
     * {@code No value for “{label}” on {date}.}. A working-day length of 0 or less counts as missing too: the engine
     * divides by it, and such a value can't be used for anything.</p>
     *
     * @param serviceFeePercent the request's fee, or {@code null} for {@link #DEFAULT_SERVICE_FEE_PERCENT}
     */
    public EngineSettings engineSettings(LocalDate date, BigDecimal serviceFeePercent) {
        Objects.requireNonNull(date, "date");
        Optional<BigDecimal> hours = value(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, date)
                .filter(h -> h.signum() > 0);
        Optional<BigDecimal> ceiling = value(PayrollSettingKey.BONUS_BASE_CEILING, date);
        Optional<BigDecimal> gst = value(PayrollSettingKey.GST_PERCENT, date);
        Optional<String> topUp = settings.choice(PayrollSettingKey.PIECE_RATE_MIN_WAGE_TOP_UP, date);
        Optional<BenefitPayout> otherPayout = payout(PayrollSettingKey.BONUS_EL_PAYOUT_OTHER, date);
        Optional<BenefitPayout> salaryPayout = payout(PayrollSettingKey.BONUS_EL_PAYOUT_SALARY, date);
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
        if (topUp.isEmpty()) {
            missing.add(PayrollSettingKey.PIECE_RATE_MIN_WAGE_TOP_UP.label());
        }
        if (otherPayout.isEmpty()) {
            missing.add(PayrollSettingKey.BONUS_EL_PAYOUT_OTHER.label());
        }
        if (salaryPayout.isEmpty()) {
            missing.add(PayrollSettingKey.BONUS_EL_PAYOUT_SALARY.label());
        }
        if (!missing.isEmpty()) {
            return new EngineSettings(null, missing);
        }
        BigDecimal fee = serviceFeePercent != null ? serviceFeePercent : DEFAULT_SERVICE_FEE_PERCENT;
        return new EngineSettings(new PaySettings(hours.get(), ceiling.get(), "ON".equals(topUp.get()),
                salaryPayout.get(), otherPayout.get(), gst.get(), fee), List.of());
    }

    /**
     * The values Try it assumes and the request can't change (design D3, D4): the Piece Rate minimum-wage top-up and
     * the two Bonus &amp; EL payout choices as Payroll Settings has them on {@code date} (note
     * {@link #settingsNote}; {@code Not set} when there is no value), then the service fee as
     * {@code Service fee {fee}% (billing, example slab)}.
     *
     * @param date              the date the settings are read for (Try it's date, or today for the form rules)
     * @param serviceFeePercent the fee used, or {@code null} for {@link #DEFAULT_SERVICE_FEE_PERCENT}
     */
    public List<Assumption> assumptions(LocalDate date, BigDecimal serviceFeePercent) {
        Objects.requireNonNull(date, "date");
        BigDecimal fee = serviceFeePercent != null ? serviceFeePercent : DEFAULT_SERVICE_FEE_PERCENT;
        List<Assumption> assumptions = new ArrayList<>();
        for (PayrollSettingKey key : ASSUMED) {
            Optional<SettingValue> value = settings.valueOn(key, date);
            assumptions.add(new Assumption(key.label(),
                    value.map(v -> PayrollSettingValues.display(key, v)).orElse("Not set"), settingsNote(date)));
        }
        assumptions.add(new Assumption("Service fee " + PayText.fmtv(fee) + "% (billing, example slab)",
                PayText.fmtv(fee) + "%", null));
        return List.copyOf(assumptions);
    }

    private Optional<BigDecimal> value(PayrollSettingKey key, LocalDate date) {
        return settings.number(key, date);
    }

    private Optional<BenefitPayout> payout(PayrollSettingKey key, LocalDate date) {
        return settings.choice(key, date).map(BenefitPayout::valueOf);
    }

    private LegalLimitDetail detail(PayrollSettingKey key, String label, String unit, LocalDate date) {
        Optional<PayrollSetting> current = settings.rowOn(key, date);
        Optional<PayrollSetting> next = settings.nextAfter(key, date);
        return new LegalLimitDetail(key.name(), label, unit,
                current.map(PayrollSetting::getValueNumber).orElse(null),
                current.map(PayrollSetting::getEffectiveFrom).orElse(null),
                next.map(PayrollSetting::getValueNumber).orElse(null),
                next.map(PayrollSetting::getEffectiveFrom).orElse(null));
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
     * @param key               the Payroll Settings key, e.g. {@code STATUTORY_MIN_BONUS_PERCENT}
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
     * @param label e.g. {@code Bonus & EL payout: Salary}
     * @param value e.g. {@code Into the fund}
     * @param note  {@link #settingsNote} for a Payroll Settings value; {@code null} for the service fee
     */
    public record Assumption(String label, String value, String note) {
    }
}
