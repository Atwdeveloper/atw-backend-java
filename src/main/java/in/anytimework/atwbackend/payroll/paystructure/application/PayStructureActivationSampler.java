package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.PaySettings;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Rule 5 at Activate (design D10, D14): runs the engine on the mockup's sample credit and reports whether any amount
 * goes below 0, so a structure that would pay a negative line can't be activated.
 *
 * <p><b>The 9 runs.</b> The sample pay rate is the sample minimum wage (₹283 a day) × 1, 1.5 and 3. Each rate
 * runs three times: with the company values at their defaults, at every lower limit, and at every upper limit,
 * because a company may pick any value between them. A Festival Pay lower limit below 1× (which would pay
 * {@code (m − 1) × day pay} below 0) is caught this way.</p>
 *
 * <p><b>The sample per type</b> (mockup L1051-1059, with {@code NORMAL_WORKING_DAY_HOURS} where the mockup has 8):
 * Salary = 283 × 30 × m a month over the normal hours; Hourly = 283 × m ÷ normal hours for 1 hour; Daily and Piece
 * Rate = 283 × m for the normal hours, 1 unit. Always 30 days in the month, age 30, ESIC eligible, no PF so far, no
 * night shift, 1 worked shift and no statutory law (the sample checks earnings, not deductions).</p>
 *
 * <p>Pure apart from its inputs (no repositories, no clock): the caller reads the settings and passes them in. The
 * signal is the engine's {@link PayResult#belowZero()}, worked out on exact amounts before rounding (design D10 v4),
 * never the rounded lines.</p>
 */
@Component
public class PayStructureActivationSampler {

    /** Design D14: the spec's example minimum wage (plan L717). A sanity sample, not a legal figure. */
    public static final BigDecimal SAMPLE_MIN_DAILY_WAGE = new BigDecimal("283");

    /** The pay-rate multipliers of the sample (mockup: minimum wage, 1.5×, 3×). */
    public static final List<BigDecimal> MULTIPLIERS = List.of(BigDecimal.ONE, new BigDecimal("1.5"), new BigDecimal("3"));

    private static final int SAMPLE_DAYS_IN_MONTH = 30;
    private static final BigDecimal SALARY_DAYS = BigDecimal.valueOf(SAMPLE_DAYS_IN_MONTH);
    private static final int SAMPLE_WORKER_AGE = 30;
    private static final int SAMPLE_WORKED_SHIFTS = 1;

    /**
     * Runs the sample. Missing settings stop it before the engine runs: the outcome then lists their labels and
     * {@link PayStructureRules#activationChecks} turns each into a {@code SETTING_MISSING} block (design D3).
     *
     * @param spec     the draft as stored; blocked base items are removed first, as Try it does
     * @param settings the engine settings on the effective date
     */
    public SampleOutcome sample(PayStructureSpec spec, PayStructureSettingsReader.EngineSettings settings) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(settings, "settings");
        if (!settings.complete()) {
            return SampleOutcome.settingsMissing(settings.missingLabels());
        }
        boolean negative = false;
        boolean error = false;
        for (PayInput input : sampleInputs(spec, settings.settings())) {
            PayResult result = PayCalculator.calculate(input);
            error |= result.hasError();
            negative |= result.belowZero();
        }
        return new SampleOutcome(negative, error, List.of());
    }

    /**
     * The 9 engine inputs, in this order: defaults × (1, 1.5, 3), every lower limit × (1, 1.5, 3), every upper limit ×
     * (1, 1.5, 3). Package-private for the test.
     */
    List<PayInput> sampleInputs(PayStructureSpec spec, PaySettings settings) {
        EnginePreparation prepared = PayStructureRules.prepareForEngine(spec);
        PayStructureSpec engineSpec = prepared.sanitizedSpec();
        List<Map<UUID, BigDecimal>> valueSets = List.of(Map.of(), lowerLimits(engineSpec), upperLimits(engineSpec));
        List<PayInput> inputs = new ArrayList<>(9);
        for (Map<UUID, BigDecimal> values : valueSets) {
            for (BigDecimal multiplier : MULTIPLIERS) {
                inputs.add(new PayInput(engineSpec, sampleFor(engineSpec.type(), multiplier, settings.normalHours()),
                        values, StatutoryLaw.none(), settings, prepared.structureNotes()));
            }
        }
        return List.copyOf(inputs);
    }

    /** The sample credit of one type at one multiplier of the sample minimum wage. */
    static PayInput.Credit sampleFor(PayStructureType type, BigDecimal multiplier, BigDecimal normalHours) {
        BigDecimal dayWage = SAMPLE_MIN_DAILY_WAGE.multiply(multiplier, PayCalculator.MC);
        BigDecimal payRate;
        BigDecimal hours;
        switch (type) {
            case SALARY -> {
                payRate = dayWage.multiply(SALARY_DAYS, PayCalculator.MC);
                hours = normalHours;
            }
            case HOURLY -> {
                // Multiply before divide (design D12): 283 × m ÷ normal hours.
                payRate = dayWage.divide(normalHours, PayCalculator.MC);
                hours = BigDecimal.ONE;
            }
            case DAILY, PIECE_RATE -> {
                payRate = dayWage;
                hours = normalHours;
            }
            default -> throw new IllegalArgumentException("Unknown type " + type);
        }
        CreditKind kind = type == PayStructureType.SALARY ? CreditKind.SALARY_MONTH : CreditKind.DAY;
        return new PayInput.Credit(kind, payRate, hours, BigDecimal.ONE, SAMPLE_DAYS_IN_MONTH, SAMPLE_WORKED_SHIFTS,
                SAMPLE_MIN_DAILY_WAGE, SAMPLE_WORKER_AGE, Set.of(), false, Map.of(), null);
    }

    private static Map<UUID, BigDecimal> lowerLimits(PayStructureSpec spec) {
        Map<UUID, BigDecimal> values = new LinkedHashMap<>();
        for (ComponentSpec c : spec.calculationOrder()) {
            if (c.companyMin() != null) {
                values.put(c.componentId(), c.companyMin());
            }
        }
        return values;
    }

    private static Map<UUID, BigDecimal> upperLimits(PayStructureSpec spec) {
        Map<UUID, BigDecimal> values = new LinkedHashMap<>();
        for (ComponentSpec c : spec.calculationOrder()) {
            if (c.companyMax() != null) {
                values.put(c.componentId(), c.companyMax());
            }
        }
        return values;
    }
}
