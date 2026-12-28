package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Capped;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Deltas;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.EarningDelta;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.Posted;
import in.anytimework.atwbackend.payroll.credit.application.CorrectionDeltas.StatutoryDelta;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.engine.BenefitPayout;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link CorrectionDeltas}: the arithmetic of a correction (plan §18 AS, step 2a-1). Pure functions over hand-made
 * engine results and real (unsaved) credit lines; no Spring, no database, no clock.
 *
 * <ul>
 *   <li>{@link CorrectionDeltas#cap}: the CA's interim ceiling rule (Q12), with the brief's golden examples (a), (b)
 *       and (c) on Employee PF's ₹1,800 a month;</li>
 *   <li>{@link CorrectionDeltas#between}: what the day should pay minus what is posted, line by line;</li>
 *   <li>{@link CorrectionDeltas#sameAsSaved}: the reproduce guard compares exactly what the credit writer saves;</li>
 *   <li>{@link CorrectionDeltas#fingerprint}: the canonical text, pinned, so its format can't drift.</li>
 * </ul>
 */
class CorrectionDeltasTest {

    private static final Instant NOW = Instant.parse("2026-12-11T00:30:00Z");
    /** A Thursday in December 2026. */
    private static final LocalDate DATE = LocalDate.of(2026, 12, 10);
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);

    private static final UUID ASSIGNMENT = id("assignment");
    private static final UUID ORIGINAL = id("original credit");
    private static final UUID CORRECTION = id("earlier correction credit");

    private static final UUID BASIC = id("Basic Pay");
    private static final UUID HRA = id("House Rent Allowance");
    private static final UUID NIGHT = id("Night Allowance");
    private static final UUID BONUS = id("Bonus");
    private static final UUID EMPLOYEE_PF = id("Employee PF");
    private static final UUID EMPLOYER_EPF = id("Employer EPF");
    private static final UUID EMPLOYEE_ESIC = id("Employee ESIC");
    private static final Map<UUID, UUID> RATE_IDS = Map.of(
            EMPLOYEE_PF, id("rate Employee PF"),
            EMPLOYER_EPF, id("rate Employer EPF"),
            EMPLOYEE_ESIC, id("rate Employee ESIC"));
    /** Employee PF's monthly ceiling: 12% of ₹15,000. */
    private static final BigDecimal PF_CAP = new BigDecimal("1800");

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("correction-deltas-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }

    // =================================================================================================================
    // cap(): the monthly wage ceiling (Q12)
    // =================================================================================================================

    @Test
    void cap_goldenExampleA_anIncreaseIsCutToTheMonthsHeadroom_andTheRestIsLimited() {
        // Posted ₹60, target ₹90 (+₹30), ₹1,790 already used this month: ₹10 of room.
        Capped capped = CorrectionDeltas.cap(money("30"), BigDecimal.ZERO, money("1790"), PF_CAP);

        assertThat(capped.lineAmount()).isEqualByComparingTo("10");
        assertThat(capped.limitedChange()).isEqualByComparingTo("20");
    }

    @Test
    void cap_goldenExampleB_aDecreaseUsesUpTheLimitedPartFirst_thenRefundsTheRest() {
        // After (a): ₹70 deducted + ₹20 limited = ₹90 effective; the target falls to ₹50 (−₹40).
        Capped capped = CorrectionDeltas.cap(money("-40"), money("20"), money("1800"), PF_CAP);

        assertThat(capped.lineAmount()).isEqualByComparingTo("-20");
        assertThat(capped.limitedChange()).isEqualByComparingTo("-20");
        // Left: ₹70 − ₹20 = ₹50 deducted, ₹20 − ₹20 = nothing limited.
    }

    @Test
    void cap_goldenExampleC_anIncreaseWithRoom_isPostedInFull_andTheOldLimitedPartStays() {
        // Instead of (b): the target rises to ₹120 (+₹30 on the effective ₹90) in a month with room.
        Capped capped = CorrectionDeltas.cap(money("30"), money("20"), money("1000"), PF_CAP);

        assertThat(capped.lineAmount()).isEqualByComparingTo("30");
        assertThat(capped.limitedChange()).isEqualByComparingTo("0");
        // ₹100 deducted; the ₹20 limited stays limited: it is never collected later (spec §3.2).
    }

    @Test
    void cap_aMonthAtOrOverItsCeiling_hasNoRoom_soTheWholeIncreaseIsLimited() {
        assertThat(CorrectionDeltas.cap(money("30"), BigDecimal.ZERO, money("1800"), PF_CAP))
                .isEqualTo(new Capped(money("0.000000"), money("30.000000")));
        assertThat(CorrectionDeltas.cap(money("30"), BigDecimal.ZERO, money("1850"), PF_CAP))
                .isEqualTo(new Capped(money("0.000000"), money("30.000000")));
    }

    @Test
    void cap_aDecreaseBiggerThanTheLimitedPart_refundsTheRestInFull() {
        assertThat(CorrectionDeltas.cap(money("-50"), money("20"), money("900"), PF_CAP))
                .isEqualTo(new Capped(money("-30.000000"), money("-20.000000")));
    }

    @Test
    void cap_aDecreaseWithNothingLimited_isRefundedInFull_whateverTheMonthUsed() {
        assertThat(CorrectionDeltas.cap(money("-40"), BigDecimal.ZERO, money("1800"), PF_CAP))
                .isEqualTo(new Capped(money("-40.000000"), money("0.000000")));
        assertThat(CorrectionDeltas.cap(money("-40"), BigDecimal.ZERO, BigDecimal.ZERO, PF_CAP))
                .isEqualTo(new Capped(money("-40.000000"), money("0.000000")));
    }

    @Test
    void cap_noChange_postsNothing_andLimitsNothing() {
        assertThat(CorrectionDeltas.cap(BigDecimal.ZERO, money("20"), money("1790"), PF_CAP))
                .isEqualTo(new Capped(money("0.000000"), money("0.000000")));
        // A change below half a millionth of a rupee is no change at 6 decimals.
        assertThat(CorrectionDeltas.cap(money("0.0000004"), BigDecimal.ZERO, money("1790"), PF_CAP))
                .isEqualTo(new Capped(money("0.000000"), money("0.000000")));
    }

    @Test
    void cap_worksAtSixDecimals_andItsTwoPartsAlwaysAddUpToTheChange() {
        Capped increase = CorrectionDeltas.cap(money("10.1234567"), BigDecimal.ZERO, money("1794.9999996"),
                PF_CAP);
        Capped decrease = CorrectionDeltas.cap(money("-7.7777777"), money("2.5"), money("100"), PF_CAP);

        assertThat(increase).isEqualTo(new Capped(money("5.000000"), money("5.123457")));
        assertThat(increase.lineAmount().add(increase.limitedChange())).isEqualByComparingTo("10.123457");
        assertThat(decrease).isEqualTo(new Capped(money("-5.277778"), money("-2.500000")));
        assertThat(decrease.lineAmount().add(decrease.limitedChange())).isEqualByComparingTo("-7.777778");
    }

    @Test
    void cap_aNegativeLimitedPartCountsAsNothing() {
        assertThat(CorrectionDeltas.cap(money("-40"), money("-5"), money("100"), PF_CAP))
                .isEqualTo(new Capped(money("-40.000000"), money("0.000000")));
    }

    // =================================================================================================================
    // between() and cap() together: the golden chain on Employee PF
    // =================================================================================================================

    @Test
    void goldenChain_aThenB_convergesOnTheLatestTarget_withNothingLeftLimited() {
        PayrollCreditStatutory originalPf = savedPf(ORIGINAL, "500", "60");

        // (a) Target ₹90 on a base of ₹750, with ₹1,790 already used in the month.
        StatutoryDelta a = onlyStatutory(CorrectionDeltas.between(result()
                .wallet(BASIC, "750").statutory(EMPLOYEE_PF, PaidBy.WORKER, "750", "90").build(),
                posted(List.of(originalPf), Map.of())));
        assertThat(a).isEqualTo(new StatutoryDelta(EMPLOYEE_PF, PaidBy.WORKER, money("250.000000"),
                money("30.000000"), money("0.000000")));
        Capped cappedA = CorrectionDeltas.cap(a.effectiveDelta(), a.limitedSoFar(), money("1790"), PF_CAP);
        assertThat(cappedA).isEqualTo(new Capped(money("10.000000"), money("20.000000")));

        // (b) Then a target of ₹50: posted ₹60 + ₹10, limited ₹20, so the effective posted amount is ₹90.
        PayrollCreditStatutory correctionPf = PayrollCreditStatutory.correction(CORRECTION, EMPLOYEE_PF,
                RATE_IDS.get(EMPLOYEE_PF), PaidBy.WORKER, a.baseDelta(), cappedA.lineAmount(), null);
        StatutoryDelta b = onlyStatutory(CorrectionDeltas.between(result()
                .wallet(BASIC, "416.666667").statutory(EMPLOYEE_PF, PaidBy.WORKER, "416.666667", "50").build(),
                posted(List.of(originalPf, correctionPf), Map.of(EMPLOYEE_PF, cappedA.limitedChange()))));
        assertThat(b.effectiveDelta()).isEqualByComparingTo("-40");
        assertThat(b.limitedSoFar()).isEqualByComparingTo("20");
        Capped cappedB = CorrectionDeltas.cap(b.effectiveDelta(), b.limitedSoFar(), money("1800"), PF_CAP);
        assertThat(cappedB).isEqualTo(new Capped(money("-20.000000"), money("-20.000000")));

        // Deducted: 60 + 10 − 20 = 50, the latest target; limited: 20 − 20 = 0.
        assertThat(money("60").add(cappedA.lineAmount()).add(cappedB.lineAmount())).isEqualByComparingTo("50");
        assertThat(cappedA.limitedChange().add(cappedB.limitedChange())).isEqualByComparingTo("0");
    }

    @Test
    void goldenChain_aThenC_postsTheWholeIncreaseWhenThereIsRoom_andTheOldLimitedPartStays() {
        PayrollCreditStatutory originalPf = savedPf(ORIGINAL, "500", "60");
        PayrollCreditStatutory correctionPf = PayrollCreditStatutory.correction(CORRECTION, EMPLOYEE_PF,
                RATE_IDS.get(EMPLOYEE_PF), PaidBy.WORKER, money("250"), money("10"), null);

        StatutoryDelta c = onlyStatutory(CorrectionDeltas.between(result()
                .wallet(BASIC, "1000").statutory(EMPLOYEE_PF, PaidBy.WORKER, "1000", "120").build(),
                posted(List.of(originalPf, correctionPf), Map.of(EMPLOYEE_PF, money("20")))));
        Capped cappedC = CorrectionDeltas.cap(c.effectiveDelta(), c.limitedSoFar(), money("1000"), PF_CAP);

        assertThat(c.effectiveDelta()).isEqualByComparingTo("30");
        assertThat(cappedC).isEqualTo(new Capped(money("30.000000"), money("0.000000")));
        // Deducted: 60 + 10 + 30 = 100; limited stays 20.
        assertThat(money("70").add(cappedC.lineAmount())).isEqualByComparingTo("100");
    }

    // =================================================================================================================
    // between(): target − posted, line by line
    // =================================================================================================================

    @Test
    void between_earnings_areTargetMinusPosted_perComponent_inComponentOrder() {
        PayResult target = result()
                .wallet(BASIC, "800")
                .wallet(HRA, "50")
                .fund(BONUS, "66.64")
                .build();
        List<PayrollCreditEarning> postedEarnings = List.of(
                savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "700"),
                savedEarning(ORIGINAL, NIGHT, PaySection.EXTRA_PAY, PayDestination.WALLET, "30"),
                savedEarning(ORIGINAL, BONUS, PaySection.BENEFITS, PayDestination.FUND, "58.31"));

        Deltas deltas = CorrectionDeltas.between(target, new Posted(postedEarnings, List.of(), BigDecimal.ZERO,
                Map.of()));

        assertThat(deltas.earnings()).extracting(EarningDelta::payComponentId)
                .containsExactlyElementsOf(Stream.of(BASIC, HRA, NIGHT, BONUS)
                        .sorted((x, y) -> x.toString().compareTo(y.toString())).toList());
        Map<UUID, EarningDelta> byComponent = deltas.earnings().stream()
                .collect(Collectors.toMap(EarningDelta::payComponentId, Function.identity()));
        assertThat(byComponent.get(BASIC).amount()).isEqualTo(money("100.000000"));
        assertThat(byComponent.get(HRA).amount()).isEqualTo(money("50.000000"));
        assertThat(byComponent.get(NIGHT).amount()).isEqualTo(money("-30.000000"));
        assertThat(byComponent.get(BONUS).amount()).isEqualTo(money("8.330000"));
        // A line keeps the target's shape, or the posted line's when the component no longer pays.
        assertThat(byComponent.get(BONUS).goesTo()).isEqualTo(PayDestination.FUND);
        assertThat(byComponent.get(BONUS).section()).isEqualTo(PaySection.BENEFITS);
        assertThat(byComponent.get(NIGHT).section()).isEqualTo(PaySection.EXTRA_PAY);
        assertThat(byComponent.get(NIGHT).goesTo()).isEqualTo(PayDestination.WALLET);
        assertThat(byComponent.get(BASIC).insidePayRate()).isTrue();
        assertThat(deltas.isZero()).isFalse();
    }

    @Test
    void between_aComponentsExtraPayPart_isItsOwnLine() {
        PayResult target = result().wallet(BASIC, "700").extraPayPart(BASIC, "50").build();
        Posted posted = new Posted(List.of(savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP,
                PayDestination.WALLET, "700")), List.of(), BigDecimal.ZERO, Map.of());

        Deltas deltas = CorrectionDeltas.between(target, posted);

        assertThat(deltas.earnings()).singleElement().satisfies(e -> {
            assertThat(e.payComponentId()).isEqualTo(BASIC);
            assertThat(e.extraPayPart()).isTrue();
            assertThat(e.amount()).isEqualTo(money("50.000000"));
        });
    }

    @Test
    void between_aZeroTarget_reversesEverythingPosted_includingTheLimitedPart() {
        Posted posted = new Posted(
                List.of(savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "700")),
                List.of(savedPf(ORIGINAL, "700", "84"), savedStatutory(ORIGINAL, EMPLOYER_EPF, PaidBy.COMPANY,
                        "700", "25.69")),
                money("10"), Map.of(EMPLOYEE_PF, money("20")));

        Deltas deltas = CorrectionDeltas.between(null, posted);

        assertThat(deltas.earnings()).singleElement().extracting(EarningDelta::amount)
                .isEqualTo(money("-700.000000"));
        assertThat(deltas.statutory()).containsExactlyInAnyOrder(
                new StatutoryDelta(EMPLOYEE_PF, PaidBy.WORKER, money("-700.000000"), money("-104.000000"),
                        money("20.000000")),
                new StatutoryDelta(EMPLOYER_EPF, PaidBy.COMPANY, money("-700.000000"), money("-25.690000"),
                        money("0.000000")));
        assertThat(deltas.minWageTopUp()).isEqualTo(money("-10.000000"));
    }

    @Test
    void between_countsTheOriginalAndItsCorrectionsSoFar_soGoingBackPostsTheExactReverse() {
        PayResult originalFacts = result()
                .wallet(BASIC, "700")
                .statutory(EMPLOYEE_PF, PaidBy.WORKER, "700", "84")
                .build();
        Posted posted = new Posted(
                List.of(savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "700"),
                        PayrollCreditEarning.arrears(CORRECTION, BASIC, PaySection.PAY_RATE_BREAKUP, true, false,
                                PayDestination.WALLET, money("-350"))),
                List.of(savedPf(ORIGINAL, "700", "84"), PayrollCreditStatutory.correction(CORRECTION, EMPLOYEE_PF,
                        RATE_IDS.get(EMPLOYEE_PF), PaidBy.WORKER, money("-350"), money("-42"), null)),
                BigDecimal.ZERO, Map.of());

        Deltas deltas = CorrectionDeltas.between(originalFacts, posted);

        assertThat(deltas.earnings()).singleElement().extracting(EarningDelta::amount)
                .isEqualTo(money("350.000000"));
        assertThat(deltas.statutory()).containsExactly(new StatutoryDelta(EMPLOYEE_PF, PaidBy.WORKER,
                money("350.000000"), money("42.000000"), money("0.000000")));
    }

    @Test
    void between_nothingChanged_isZero_andATargetLineOfNothingIsNoChange() {
        PayResult target = result()
                .wallet(BASIC, "700")
                .wallet(HRA, "0")
                .statutory(EMPLOYEE_PF, PaidBy.WORKER, "700", "84")
                .build();
        Posted posted = new Posted(
                List.of(savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET,
                        "700.000000")),
                List.of(savedPf(ORIGINAL, "700.000000", "84.000000")), BigDecimal.ZERO, Map.of());

        Deltas deltas = CorrectionDeltas.between(target, posted);

        assertThat(deltas.earnings()).isEmpty();
        assertThat(deltas.statutory()).isEmpty();
        assertThat(deltas.isZero()).isTrue();
    }

    @Test
    void between_theTopUp_isTargetMinusPosted_andAMissingTargetTopUpIsNothing() {
        PayResult withTopUp = result().wallet(BASIC, "283").topUp("15").build();
        PayResult withoutTopUp = result().wallet(BASIC, "283").topUp(null).build();
        Posted posted = new Posted(List.of(savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP,
                PayDestination.WALLET, "283")), List.of(), money("10"), Map.of());

        assertThat(CorrectionDeltas.between(withTopUp, posted).minWageTopUp()).isEqualTo(money("5.000000"));
        assertThat(CorrectionDeltas.between(withoutTopUp, posted).minWageTopUp()).isEqualTo(money("-10.000000"));
        assertThat(CorrectionDeltas.between(withoutTopUp, new Posted(posted.earnings(), List.of(), BigDecimal.ZERO,
                Map.of())).isZero()).isTrue();
    }

    @Test
    void between_aStatutoryRowOnlyInTheTarget_takesTheTargetsPayer() {
        PayResult target = result()
                .wallet(BASIC, "700")
                .statutory(EMPLOYEE_ESIC, PaidBy.WORKER, "700", "5.25")
                .build();
        Posted posted = new Posted(List.of(savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP,
                PayDestination.WALLET, "700")), List.of(), BigDecimal.ZERO, Map.of());

        assertThat(CorrectionDeltas.between(target, posted).statutory()).containsExactly(new StatutoryDelta(
                EMPLOYEE_ESIC, PaidBy.WORKER, money("700.000000"), money("5.250000"), money("0.000000")));
    }

    @Test
    void deltas_withOnlyAStatutoryChange_isNotZero_evenIfTheCeilingWillCutItAll() {
        Deltas deltas = new Deltas(List.of(), List.of(new StatutoryDelta(EMPLOYEE_PF, PaidBy.WORKER,
                BigDecimal.ZERO, money("30"), BigDecimal.ZERO)), BigDecimal.ZERO);

        assertThat(deltas.isZero()).isFalse();
    }

    // =================================================================================================================
    // sameAsSaved(): the reproduce guard
    // =================================================================================================================

    @Test
    void sameAsSaved_aRunThatGivesBackTheSavedCredit_hasNoDifference() {
        PayResult replay = dailyDay().build();
        PayrollCredit original = original("736.64", "84", "25.69", "36.64", "0", false);

        assertThat(CorrectionDeltas.sameAsSaved(replay, original, savedEarnings(replay), savedStatutory(replay),
                RATE_IDS::get)).isEmpty();
    }

    @Test
    void sameAsSaved_comparesAtSixDecimals() {
        PayResult replay = dailyDay().build();
        PayrollCredit original = original("736.640000", "84.000000", "25.690000", "36.640000", "0.000000", false);
        List<PayrollCreditEarning> earnings = List.of(
                savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "700.000000"),
                savedEarning(ORIGINAL, BONUS, PaySection.BENEFITS, PayDestination.FUND, "36.6400004"));

        assertThat(CorrectionDeltas.sameAsSaved(replay, original, earnings, savedStatutory(replay), RATE_IDS::get))
                .isEmpty();
    }

    @Test
    void sameAsSaved_aSavedLineThatDiffers_isADifference_evenAtTheSixthDecimal() {
        PayResult replay = dailyDay().build();
        PayrollCredit original = original("736.64", "84", "25.69", "36.64", "0", false);
        List<PayrollCreditEarning> tampered = List.of(
                savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "700.000001"),
                savedEarning(ORIGINAL, BONUS, PaySection.BENEFITS, PayDestination.FUND, "36.64"));

        assertThat(CorrectionDeltas.sameAsSaved(replay, original, tampered, savedStatutory(replay), RATE_IDS::get))
                .singleElement().asString().startsWith("earning " + BASIC).contains("700.000001");
    }

    @Test
    void sameAsSaved_aLineSavedButNotWorkedOutAgain_orTheReverse_isADifference() {
        PayResult replay = dailyDay().build();
        PayrollCredit original = original("736.64", "84", "25.69", "36.64", "0", false);
        List<PayrollCreditEarning> extra = new ArrayList<>(savedEarnings(replay));
        extra.add(savedEarning(ORIGINAL, NIGHT, PaySection.EXTRA_PAY, PayDestination.WALLET, "30"));

        assertThat(CorrectionDeltas.sameAsSaved(replay, original, extra, savedStatutory(replay), RATE_IDS::get))
                .singleElement().asString().contains("not worked out again");
        assertThat(CorrectionDeltas.sameAsSaved(replay, original, savedEarnings(replay).subList(0, 1),
                savedStatutory(replay), RATE_IDS::get)).singleElement().asString().contains("but not saved");
    }

    @Test
    void sameAsSaved_aLineGoingElsewhere_isADifference() {
        PayResult replay = dailyDay().build();
        PayrollCredit original = original("736.64", "84", "25.69", "36.64", "0", false);
        List<PayrollCreditEarning> earnings = List.of(
                savedEarning(ORIGINAL, BASIC, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "700"),
                savedEarning(ORIGINAL, BONUS, PaySection.BENEFITS, PayDestination.WALLET, "36.64"));

        assertThat(CorrectionDeltas.sameAsSaved(replay, original, earnings, savedStatutory(replay), RATE_IDS::get))
                .singleElement().asString().contains("saved to WALLET, worked out again to FUND");
    }

    @Test
    void sameAsSaved_aStatutoryLineOnAnotherRateRow_orAnotherAmount_isADifference() {
        PayResult replay = dailyDay().build();
        PayrollCredit original = original("736.64", "84", "25.69", "36.64", "0", false);
        UUID otherRate = id("another Employee PF rate row");
        Function<UUID, UUID> lawRates = componentId -> componentId.equals(EMPLOYEE_PF) ? otherRate
                : RATE_IDS.get(componentId);
        List<PayrollCreditStatutory> otherAmount = List.of(savedPf(ORIGINAL, "700", "83.99"),
                savedStatutory(ORIGINAL, EMPLOYER_EPF, PaidBy.COMPANY, "700", "25.69"));

        assertThat(CorrectionDeltas.sameAsSaved(replay, original, savedEarnings(replay), savedStatutory(replay),
                lawRates)).singleElement().asString().contains("rate row");
        assertThat(CorrectionDeltas.sameAsSaved(replay, original, savedEarnings(replay), otherAmount,
                RATE_IDS::get)).singleElement().asString().contains("statutory " + EMPLOYEE_PF + " amount");
    }

    @Test
    void sameAsSaved_aRowWithNothingToExplainIsNotExpected_butAZeroRowWithANoteIs() {
        PayResult nothingToExplain = dailyDay().statutory(EMPLOYEE_ESIC, PaidBy.WORKER, "0", "0").build();
        PayResult zeroWithNote = dailyDay().statutory(EMPLOYEE_ESIC, PaidBy.WORKER, "0", "0", "Not eligible").build();
        PayrollCredit original = original("736.64", "84", "25.69", "36.64", "0", false);
        List<PayrollCreditStatutory> saved = savedStatutory(dailyDay().build());

        assertThat(CorrectionDeltas.sameAsSaved(nothingToExplain, original, savedEarnings(nothingToExplain), saved,
                RATE_IDS::get)).isEmpty();
        assertThat(CorrectionDeltas.sameAsSaved(zeroWithNote, original, savedEarnings(zeroWithNote), saved,
                RATE_IDS::get)).singleElement().asString().contains("but not saved");
        // The note itself is words, not compared.
        assertThat(CorrectionDeltas.sameAsSaved(zeroWithNote, original, savedEarnings(zeroWithNote),
                savedStatutory(dailyDay().statutory(EMPLOYEE_ESIC, PaidBy.WORKER, "0", "0", "Other words").build()),
                RATE_IDS::get)).isEmpty();
    }

    @Test
    void sameAsSaved_theCreditsTotals_mustMatchTheRun() {
        PayResult replay = dailyDay().build();
        List<PayrollCreditEarning> earnings = savedEarnings(replay);
        List<PayrollCreditStatutory> statutory = savedStatutory(replay);

        assertThat(CorrectionDeltas.sameAsSaved(replay, original("736.65", "84", "25.69", "36.64", "0", false),
                earnings, statutory, RATE_IDS::get)).singleElement().asString()
                .isEqualTo("gross: saved 736.650000, worked out again 736.640000");
        assertThat(CorrectionDeltas.sameAsSaved(replay, original("736.64", "84", "25.69", "36.64", "1", false),
                earnings, statutory, RATE_IDS::get)).singleElement().asString().startsWith("minimum-wage top-up");
        assertThat(CorrectionDeltas.sameAsSaved(replay, original("736.64", "84", "25.69", "36.64", "0", true),
                earnings, statutory, RATE_IDS::get)).singleElement().asString().startsWith("below the minimum wage");
        PayResult lowDay = dailyDay().lowDay().build();
        assertThat(CorrectionDeltas.sameAsSaved(lowDay, original("736.64", "84", "25.69", "36.64", "0", true),
                savedEarnings(lowDay), savedStatutory(lowDay), RATE_IDS::get)).isEmpty();
    }

    @Test
    void sameAsSaved_aMissingTopUpInTheRun_isNothing() {
        PayResult replay = dailyDay().topUp(null).build();

        assertThat(CorrectionDeltas.sameAsSaved(replay, original("736.64", "84", "25.69", "36.64", "0", false),
                savedEarnings(replay), savedStatutory(replay), RATE_IDS::get)).isEmpty();
    }

    // =================================================================================================================
    // fingerprint()
    // =================================================================================================================

    @Test
    void fingerprint_isTheSha256OfTheDocumentedText() {
        CorrectionPreview.CreditCorrection change = change(ORIGINAL, "RELEASED", "AT_ONCE",
                List.of(new CorrectionPreview.EarningChange(BASIC, false, money("-350"))),
                List.of(new CorrectionPreview.StatutoryChange(EMPLOYEE_PF, "WORKER", money("-350"), money("-42"),
                        BigDecimal.ZERO)));

        String expected = "v1|" + ASSIGNMENT + "|2026-12-10"
                + "\nC|" + ORIGINAL + "|2026-12|RELEASED|AT_ONCE|-350.000000|-42.000000|-12.845000|0.000000|0.000000"
                + "\nE|" + BASIC + "|false|-350.000000"
                + "\nS|" + EMPLOYEE_PF + "|WORKER|-350.000000|-42.000000|0.000000";
        assertThat(CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of(change))).isEqualTo(sha256(expected))
                .matches("[0-9a-f]{64}");
    }

    @Test
    void fingerprint_ofNothingToPost_isTheSha256OfTheHeaderLine() {
        assertThat(CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of()))
                .isEqualTo(sha256("v1|" + ASSIGNMENT + "|2026-12-10"));
    }

    @Test
    void fingerprint_writesAMissingReleaseKindAsADash() {
        CorrectionPreview.CreditCorrection pending = change(ORIGINAL, "PENDING", null, List.of(), List.of());

        assertThat(CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of(pending))).isEqualTo(sha256(
                "v1|" + ASSIGNMENT + "|2026-12-10"
                        + "\nC|" + ORIGINAL + "|2026-12|PENDING|-|-350.000000|-42.000000|-12.845000|0.000000"
                        + "|0.000000"));
    }

    @Test
    void fingerprint_sortsEachChangesLines_butKeepsTheOrderOfTheChanges() {
        List<CorrectionPreview.EarningChange> earnings = List.of(
                new CorrectionPreview.EarningChange(BASIC, true, money("5")),
                new CorrectionPreview.EarningChange(HRA, false, money("-10")),
                new CorrectionPreview.EarningChange(BASIC, false, money("-350")));
        List<CorrectionPreview.StatutoryChange> statutory = List.of(
                new CorrectionPreview.StatutoryChange(EMPLOYEE_PF, "WORKER", money("-350"), money("-42"),
                        BigDecimal.ZERO),
                new CorrectionPreview.StatutoryChange(EMPLOYER_EPF, "COMPANY", money("-350"), money("-12.845"),
                        BigDecimal.ZERO));
        CorrectionPreview.CreditCorrection one = change(ORIGINAL, "RELEASED", "AT_ONCE", earnings, statutory);
        CorrectionPreview.CreditCorrection shuffled = change(ORIGINAL, "RELEASED", "AT_ONCE",
                List.of(earnings.get(2), earnings.get(0), earnings.get(1)),
                List.of(statutory.get(1), statutory.get(0)));
        CorrectionPreview.CreditCorrection other = change(CORRECTION, "RELEASED", "AT_ONCE", List.of(), List.of());

        assertThat(CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of(one, other)))
                .isEqualTo(CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of(shuffled, other)))
                .isNotEqualTo(CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of(other, one)));
    }

    @Test
    void fingerprint_changesWithAnyPostedAmount_orTheMonth_orTheMoneyState() {
        String base = CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of(change(ORIGINAL, "RELEASED", "AT_ONCE",
                List.of(), List.of(new CorrectionPreview.StatutoryChange(EMPLOYEE_PF, "WORKER", money("100"),
                        money("10"), money("20"))))));
        String lessNotDeducted = CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of(change(ORIGINAL, "RELEASED",
                "AT_ONCE", List.of(), List.of(new CorrectionPreview.StatutoryChange(EMPLOYEE_PF, "WORKER",
                        money("100"), money("10"), money("19.999999"))))));
        String pending = CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of(change(ORIGINAL, "PENDING", null,
                List.of(), List.of(new CorrectionPreview.StatutoryChange(EMPLOYEE_PF, "WORKER", money("100"),
                        money("10"), money("20"))))));
        String sameButScaled = CorrectionDeltas.fingerprint(ASSIGNMENT, DATE, List.of(change(ORIGINAL, "RELEASED",
                "AT_ONCE", List.of(), List.of(new CorrectionPreview.StatutoryChange(EMPLOYEE_PF, "WORKER",
                        money("100.000000"), money("10.0"), money("20.00000000"))))));

        assertThat(base).isNotEqualTo(lessNotDeducted).isNotEqualTo(pending).isEqualTo(sameButScaled);
    }

    // =================================================================================================================
    // Fixtures
    // =================================================================================================================

    /**
     * A Daily day: Basic ₹700 in the wallet and a ₹36.64 Bonus into the fund; Employee PF ₹84 and Employer EPF ₹25.69
     * on ₹700.
     */
    private static Result dailyDay() {
        return result()
                .wallet(BASIC, "700")
                .fund(BONUS, "36.64")
                .statutory(EMPLOYEE_PF, PaidBy.WORKER, "700", "84")
                .statutory(EMPLOYER_EPF, PaidBy.COMPANY, "700", "25.69");
    }

    /** A saved original Daily credit with these totals (RELEASED at once; only its numbers matter here). */
    private static PayrollCredit original(String gross, String worker, String company, String fund, String topUp,
                                          boolean belowMinimumWage) {
        PayrollCredit credit = new PayrollCredit(new PayrollCredit.Draft(ASSIGNMENT, id("worker"), id("company"),
                id("attendance"), DATE, DECEMBER, CreditType.DAY, false, id("vacancy pay structure"),
                id("pay structure version"), id("minimum wage rate"), "{}", money(gross), money(worker),
                money(company), money(fund), BigDecimal.ZERO, money(topUp), belowMinimumWage, null,
                PayStructureType.DAILY, false, false, false, NOW));
        ReflectionTestUtils.setField(credit, "id", ORIGINAL);
        return credit;
    }

    /** The earning lines the credit writer saves for a result: every line that isn't ₹0. */
    private static List<PayrollCreditEarning> savedEarnings(PayResult result) {
        return result.lines().stream()
                .filter(l -> l.amount().signum() != 0)
                .map(l -> PayrollCreditEarning.component(ORIGINAL, l))
                .toList();
    }

    /** The statutory lines the credit writer saves for a result: every row with something to explain. */
    private static List<PayrollCreditStatutory> savedStatutory(PayResult result) {
        return result.statutoryRows().stream()
                .filter(r -> r.base().signum() != 0 || r.amount().signum() != 0 || r.note() != null)
                .map(r -> new PayrollCreditStatutory(ORIGINAL, r.componentId(), RATE_IDS.get(r.componentId()),
                        r.paidBy(), r.base(), r.amount(), r.note()))
                .toList();
    }

    private static PayrollCreditEarning savedEarning(UUID creditId, UUID componentId, PaySection section,
                                                     PayDestination goesTo, String amount) {
        return PayrollCreditEarning.component(creditId, new PayResult.Line(componentId, "line", "line", section,
                ComponentKind.ALLOWANCE, money(amount), "formula", section == PaySection.PAY_RATE_BREAKUP, true,
                goesTo, false));
    }

    private static PayrollCreditStatutory savedPf(UUID creditId, String base, String amount) {
        return savedStatutory(creditId, EMPLOYEE_PF, PaidBy.WORKER, base, amount);
    }

    private static PayrollCreditStatutory savedStatutory(UUID creditId, UUID componentId, PaidBy paidBy, String base,
                                                         String amount) {
        return new PayrollCreditStatutory(creditId, componentId, RATE_IDS.get(componentId), paidBy, money(base),
                money(amount), null);
    }

    private static Posted posted(List<PayrollCreditStatutory> statutory, Map<UUID, BigDecimal> limited) {
        return new Posted(List.of(), statutory, BigDecimal.ZERO, limited);
    }

    /** The one statutory change of a delta that has exactly one (the earning lines are ignored). */
    private static StatutoryDelta onlyStatutory(Deltas deltas) {
        assertThat(deltas.statutory()).hasSize(1);
        return deltas.statutory().get(0);
    }

    /** A change worth −₹350 gross, −₹42 worker statutory and −₹12.845 company statutory, in December. */
    private static CorrectionPreview.CreditCorrection change(UUID originalId, String status, String releaseKind,
                                                             List<CorrectionPreview.EarningChange> earnings,
                                                             List<CorrectionPreview.StatutoryChange> statutory) {
        return new CorrectionPreview.CreditCorrection(originalId, "DAY", DECEMBER, status, releaseKind,
                money("-350"), money("-42"), money("-12.845"), BigDecimal.ZERO, BigDecimal.ZERO, money("-308"),
                earnings, statutory, List.of());
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Result result() {
        return new Result();
    }

    /** A hand-made engine result; only the lines, statutory rows, top-up and low-day flag matter here. */
    private static final class Result {

        private final List<PayResult.Line> lines = new ArrayList<>();
        private final List<PayResult.StatutoryRow> rows = new ArrayList<>();
        private BigDecimal topUp = BigDecimal.ZERO;
        private boolean lowDay;

        Result wallet(UUID componentId, String amount) {
            return line(componentId, PaySection.PAY_RATE_BREAKUP, amount, PayDestination.WALLET, false);
        }

        Result extraPayPart(UUID componentId, String amount) {
            return line(componentId, PaySection.EXTRA_PAY, amount, PayDestination.WALLET, true);
        }

        Result fund(UUID componentId, String amount) {
            return line(componentId, PaySection.BENEFITS, amount, PayDestination.FUND, false);
        }

        private Result line(UUID componentId, PaySection section, String amount, PayDestination goesTo,
                            boolean extraPayPart) {
            lines.add(new PayResult.Line(componentId, "line", "line", section, ComponentKind.ALLOWANCE,
                    money(amount), "formula", section == PaySection.PAY_RATE_BREAKUP, true, goesTo, extraPayPart));
            return this;
        }

        Result statutory(UUID componentId, PaidBy paidBy, String base, String amount, String note) {
            rows.add(new PayResult.StatutoryRow(id("category"), "EPF", "EPF", componentId, "row", paidBy,
                    money(base), money("12"), money(amount), note));
            return this;
        }

        Result statutory(UUID componentId, PaidBy paidBy, String base, String amount) {
            return statutory(componentId, paidBy, base, amount, null);
        }

        Result topUp(String amount) {
            this.topUp = amount == null ? null : money(amount);
            return this;
        }

        Result lowDay() {
            this.lowDay = true;
            return this;
        }

        PayResult build() {
            BigDecimal total = lines.stream().map(PayResult.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal zero = BigDecimal.ZERO;
            PayResult.Totals totals = new PayResult.Totals(total, total, zero, zero, zero, zero, total, total, zero,
                    total, zero, total);
            return new PayResult(null, total, money("283"), topUp, lowDay, false, BenefitPayout.WITH_EACH_CREDIT,
                    lines, rows, totals, null, List.of(), List.of());
        }
    }
}
