package in.anytimework.atwbackend.payroll.paystructure.application;

import java.util.List;

/**
 * What the rule-5 engine sample found at Activate (design D10). The sample needs the engine
 * ({@code PayCalculator}), which the rule checker must not import, so the service runs it and passes only this
 * outcome in.
 *
 * <p>How {@link PayStructureRules#activationChecks} uses it, in this order:</p>
 * <ol>
 *   <li>{@code missingSettings} not empty → one {@code SETTING_MISSING} block per label (D3) and no sample line;</li>
 *   <li>{@code engineError} → no sample line at all, as the mockup does (the Basic / balance lines already explain
 *       the engine error);</li>
 *   <li>otherwise {@code negativeLine} → the {@code Some line goes below 0 at sample pay rates} block, else the ✅
 *       line.</li>
 * </ol>
 *
 * @param negativeLine    some earning line, on-top part or per-event amount went below 0 (−1E-9 tolerance)
 * @param engineError     the engine refused to run (no active Basic Pay or balance), or a setting was missing
 * @param missingSettings the labels of engine settings with no value on the effective date, e.g.
 *                        {@code Normal working-day hours}; a non-empty list implies {@code engineError}
 */
public record SampleOutcome(boolean negativeLine, boolean engineError, List<String> missingSettings) {

    public SampleOutcome {
        missingSettings = missingSettings == null ? List.of() : List.copyOf(missingSettings);
    }

    /** Every sample line was 0 or more. */
    public static SampleOutcome passed() {
        return new SampleOutcome(false, false, List.of());
    }

    /** Some sample line went below 0. */
    public static SampleOutcome negative() {
        return new SampleOutcome(true, false, List.of());
    }

    /** The engine could not run (no Basic Pay or no balance). */
    public static SampleOutcome engineFailed() {
        return new SampleOutcome(false, true, List.of());
    }

    /** The sample could not run because these settings have no value on the effective date. */
    public static SampleOutcome settingsMissing(List<String> labels) {
        return new SampleOutcome(false, true, labels);
    }

    /** Whether the sample line (rule 5) is left out of the list. */
    public boolean sampleOmitted() {
        return engineError || !missingSettings.isEmpty();
    }
}
