package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.BenefitPayout;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PaySettings;
import in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.daily;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.hourly;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.id;
import static in.anytimework.atwbackend.payroll.paystructure.application.RulesTestData.dec;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BASIC_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.EARNED_LEAVE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.FESTIVAL_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.NIGHT_ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OVERTIME_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.STATUTORY_BONUS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.WEEK_OFF_WORK_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.DAILY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.HOURLY;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Activate sample (rule 5, design D10 / D14) on its own: which 9 engine inputs it builds and how it reads the
 * engine's answers. Pure: no Spring, no database; the engine runs for real on the seeded specs.
 */
class PayStructureActivationSamplerTest {

    private static final PaySettings SETTINGS = settings("8");

    private final PayStructureActivationSampler sampler = new PayStructureActivationSampler();

    private static PaySettings settings(String normalHours) {
        return new PaySettings(dec(normalHours), dec("7000"), false, BenefitPayout.INTO_FUND,
                BenefitPayout.WITH_EACH_CREDIT, dec("18"), dec("8"));
    }

    private static PayStructureSettingsReader.EngineSettings complete(PaySettings settings) {
        return new PayStructureSettingsReader.EngineSettings(settings, List.of());
    }

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void everySeedPassesTheSample(PayStructureType type) {
        SampleOutcome outcome = sampler.sample(PayStructureSeedSpecs.of(type), complete(SETTINGS));

        assertThat(outcome).isEqualTo(SampleOutcome.passed());
        assertThat(outcome.sampleOmitted()).isFalse();
    }

    @Test
    void aFestivalLowerLimitBelowOneGivesANegativeLine() {
        // (m − 1) × day pay is below 0 for m = 0.5: only the lower-limit runs use 0.5, and they must catch it.
        PayStructureSpec seed = daily();
        ComponentSpec festival = seed.byId(id(DAILY, FESTIVAL_PAY)).orElseThrow();
        PayStructureSpec spec = seed.withComponent(withLimits(festival, "0.5", festival.companyMax()));

        SampleOutcome outcome = sampler.sample(spec, complete(SETTINGS));

        assertThat(outcome.negativeLine()).isTrue();
        assertThat(outcome.engineError()).isFalse();
        assertThat(outcome.missingSettings()).isEmpty();
    }

    @Test
    void noActiveBasicPayIsAnEngineError() {
        PayStructureSpec seed = daily();
        PayStructureSpec spec = seed.withComponent(seed.byId(id(DAILY, BASIC_PAY)).orElseThrow().withActive(false));

        SampleOutcome outcome = sampler.sample(spec, complete(SETTINGS));

        assertThat(outcome.engineError()).isTrue();
        assertThat(outcome.missingSettings()).isEmpty();
        assertThat(outcome.sampleOmitted()).isTrue();
    }

    @Test
    void missingSettingsStopTheSampleBeforeTheEngineRuns() {
        // This spec would give a negative line if the engine ran, so "negativeLine = false" proves it did not.
        PayStructureSpec seed = daily();
        ComponentSpec festival = seed.byId(id(DAILY, FESTIVAL_PAY)).orElseThrow();
        PayStructureSpec spec = seed.withComponent(withLimits(festival, "0.5", festival.companyMax()));
        List<String> missing = List.of(PayStructureTexts.NORMAL_WORKING_DAY_HOURS, PayStructureTexts.GST);

        SampleOutcome outcome = sampler.sample(spec, new PayStructureSettingsReader.EngineSettings(null, missing));

        assertThat(outcome).isEqualTo(SampleOutcome.settingsMissing(missing));
        assertThat(outcome.negativeLine()).isFalse();
        assertThat(outcome.missingSettings()).containsExactly("Normal working-day hours", "GST");
    }

    @Test
    void theNineRunsUseTheDefaultsThenEveryLowerLimitThenEveryUpperLimit() {
        PayStructureSpec seed = daily();
        List<PayInput> inputs = sampler.sampleInputs(seed, SETTINGS);

        assertThat(inputs).hasSize(9);
        Map<UUID, BigDecimal> lower = new LinkedHashMap<>();
        lower.put(id(DAILY, STATUTORY_BONUS), dec("8.3300"));
        lower.put(id(DAILY, EARNED_LEAVE), dec("5.0000"));
        lower.put(id(DAILY, OVERTIME_PAY), dec("1.0000"));
        lower.put(id(DAILY, NIGHT_ALLOWANCE), dec("0.0000"));
        lower.put(id(DAILY, WEEK_OFF_WORK_PAY), dec("1.0000"));
        lower.put(id(DAILY, FESTIVAL_PAY), dec("1.0000"));
        Map<UUID, BigDecimal> upper = new LinkedHashMap<>(lower);
        upper.put(id(DAILY, OVERTIME_PAY), dec("3.0000"));
        upper.put(id(DAILY, FESTIVAL_PAY), dec("3.0000"));

        for (int i = 0; i < 9; i++) {
            Map<UUID, BigDecimal> expected = i < 3 ? Map.of() : i < 6 ? lower : upper;
            assertThat(inputs.get(i).companyValues()).as("run %d", i).isEqualTo(expected);
            assertThat(inputs.get(i).spec()).as("run %d", i).isEqualTo(seed);
            assertThat(inputs.get(i).settings()).isSameAs(SETTINGS);
            assertThat(inputs.get(i).law().categories()).isEmpty();
        }
        // Each value set runs at the sample minimum wage × 1, 1.5 and 3.
        List<BigDecimal> rates = inputs.stream().map(in -> in.credit().payRate()).toList();
        assertThat(rates).usingElementComparator(BigDecimal::compareTo).containsExactly(
                dec("283"), dec("424.5"), dec("849"), dec("283"), dec("424.5"), dec("849"),
                dec("283"), dec("424.5"), dec("849"));
        PayInput.Credit sample = inputs.get(0).credit();
        assertThat(sample.hours()).isEqualByComparingTo("8");
        assertThat(sample.units()).isEqualByComparingTo("1");
        assertThat(sample.daysInMonth()).isEqualTo(30);
        assertThat(sample.workedShifts()).isEqualTo(1);
        assertThat(sample.minimumDailyWage()).isEqualByComparingTo("283");
        assertThat(sample.workerAge()).isEqualTo(30);
        assertThat(sample.notEligibleCategoryIds()).isEmpty();
        assertThat(sample.nightShift()).isFalse();
        assertThat(sample.alreadyThisMonth()).isEmpty();
        assertThat(sample.kind()).isEqualTo(CreditKind.DAY);
    }

    @Test
    void hourlySamplesOneHourAt283DividedByTheNormalHours() {
        // 10 normal hours (not the mockup's typed-in 8) proves the setting is used: 283 ÷ 10 = 28.3 an hour.
        PaySettings tenHours = settings("10");
        List<PayInput> inputs = sampler.sampleInputs(hourly(), tenHours);

        assertThat(inputs.subList(0, 3)).extracting(in -> in.credit().payRate())
                .usingElementComparator((a, b) -> ((BigDecimal) a).compareTo((BigDecimal) b))
                .containsExactly(dec("28.3"), dec("42.45"), dec("84.9"));
        assertThat(inputs).allSatisfy(in -> assertThat(in.credit().hours()).isEqualByComparingTo("1"));
        assertThat(sampler.sample(hourly(), complete(tenHours))).isEqualTo(SampleOutcome.passed());
    }

    @Test
    void salaryAndPieceRateSamplesFollowTheMockup() {
        PayInput.Credit salary = PayStructureActivationSampler.sampleFor(PayStructureType.SALARY, dec("1.5"), dec("8"));
        assertThat(salary.payRate()).isEqualByComparingTo("12735");
        assertThat(salary.kind()).isEqualTo(CreditKind.SALARY_MONTH);
        assertThat(salary.hours()).isEqualByComparingTo("8");

        PayInput.Credit piece = PayStructureActivationSampler.sampleFor(PayStructureType.PIECE_RATE, dec("3"), dec("9"));
        assertThat(piece.payRate()).isEqualByComparingTo("849");
        assertThat(piece.hours()).isEqualByComparingTo("9");
        assertThat(piece.units()).isEqualByComparingTo("1");

        PayInput.Credit hourlyOne = PayStructureActivationSampler.sampleFor(HOURLY, BigDecimal.ONE, dec("8"));
        assertThat(hourlyOne.payRate()).isEqualByComparingTo("35.375");
    }

    private static ComponentSpec withLimits(ComponentSpec c, String min, BigDecimal max) {
        return new ComponentSpec(c.componentId(), c.kind(), c.name(), c.payslipName(), c.active(), c.displayOrder(),
                c.method(), c.value(), c.insidePayRate(), dec(min), max, c.countsAsWages(), c.statutoryCategoryIds(),
                c.baseComponentIds(), c.applyBonusCeiling(), c.paidWhen(), c.startsAfter());
    }
}
