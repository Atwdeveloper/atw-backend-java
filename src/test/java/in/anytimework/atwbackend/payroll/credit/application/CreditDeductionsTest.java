package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeduction;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link CreditDeductions}: the worker's deductions on one credit (spec §9.1 step 3; plan §18 AI-9, AI-32, AX). The two
 * walls (at most {@code MAX_TOTAL_DEDUCTION_PERCENT} of the wages, and never below the minimum wage while
 * {@code MIN_WAGE_WALL} is On) are measured on the wages that reach the wallet, i.e. the gross less the part sent to
 * the funds. When the walls cut the deductions down, each line is cut in proportion and the last one takes the
 * rounding remainder. Since the deduction fix (AX) the deductions are the assignment's, a one-time deduction asks for
 * what it still owes and is marked fully recovered only by the credit that takes the last of it (carry forward). The
 * deduction lookup, the settings and the line repository are Mockito mocks.
 */
class CreditDeductionsTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private static final UUID ASSIGNMENT = id("assignment");
    private static final UUID WORKER = id("worker");
    private static final UUID CREDIT = id("credit");
    /**
     * The Salary ₹9,000 case: ₹9,000 a month is ₹300.00 a day in a 30-day month. The day's gross is ₹336.07, of which
     * ₹36.07 (Bonus and EL) goes into the funds, so ₹300.00 is what reaches the wallet: the walls are measured on it
     * (the credit writer passes gross less the fund part).
     */
    private static final BigDecimal WAGES = new BigDecimal("300.00");
    /** The day's minimum wage (the engine's floor). */
    private static final BigDecimal FLOOR = new BigDecimal("283");

    private final DeductionLookupService deductionLookup = mock(DeductionLookupService.class);
    private final PayrollSettingLookup settings = mock(PayrollSettingLookup.class);
    private final PayrollCreditDeductionRepository lines = mock(PayrollCreditDeductionRepository.class);
    private final CreditDeductions creditDeductions = new CreditDeductions(deductionLookup, settings, lines);

    private final List<PayrollCreditDeduction> savedLines = new ArrayList<>();

    @BeforeEach
    void wallsAsSeeded_andLinesRecorded() {
        when(settings.getNumber(PayrollSettingKey.MAX_TOTAL_DEDUCTION_PERCENT, DATE)).thenReturn(new BigDecimal("50"));
        when(settings.getChoice(PayrollSettingKey.MIN_WAGE_WALL, DATE)).thenReturn("ON");
        when(lines.save(any(PayrollCreditDeduction.class))).thenAnswer(invocation -> {
            PayrollCreditDeduction line = invocation.getArgument(0);
            savedLines.add(line);
            return line;
        });
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("credit-deductions-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static DeductionAmount recurring(String type, String amount) {
        return new DeductionAmount(id(type + " deduction"), id(type), type, new BigDecimal(amount), true, type);
    }

    /** A one-time deduction that still owes {@code owed} (what the lookup hands over). */
    private static DeductionAmount oneTime(String type, String owed) {
        return new DeductionAmount(id(type + " deduction"), id(type), type, new BigDecimal(owed), false, type);
    }

    private void due(DeductionAmount... deductions) {
        when(deductionLookup.dueFor(ASSIGNMENT, WORKER, DATE)).thenReturn(List.of(deductions));
    }

    private CreditDeductions.Applied take() {
        return creditDeductions.take(ASSIGNMENT, WORKER, DATE, WAGES, FLOOR);
    }

    // ---- the walls ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Salary ₹9,000: ₹300.00 to the wallet, floor ₹283 -> at most ₹17.00 (the 50% wall would allow ₹150)")
    void salary9000_theMinimumWageWallLeaves17() {
        due(recurring("Canteen", "200"));

        CreditDeductions.Applied applied = take();

        assertThat(applied.requested()).isEqualByComparingTo("200");
        assertThat(applied.applied()).isEqualByComparingTo("17.00");
        assertThat(applied.capped()).isTrue();
        assertThat(applied.wallText()).isEqualTo("minimum-wage/50%-of-wages wall");
    }

    @Test
    void minimumWageWallOff_onlyTheFiftyPercentWallApplies() {
        when(settings.getChoice(PayrollSettingKey.MIN_WAGE_WALL, DATE)).thenReturn("OFF");
        due(recurring("Canteen", "200"));

        CreditDeductions.Applied applied = take();

        // 50% of the ₹300.00 that reaches the wallet (not of the ₹336.07 gross).
        assertThat(applied.applied()).isEqualByComparingTo("150");
        assertThat(applied.capped()).isTrue();
        assertThat(applied.wallText()).isEqualTo("50%-of-wages wall");
    }

    @Test
    void underBothWalls_everythingAskedIsTaken() {
        DeductionAmount canteen = recurring("Canteen", "10");
        DeductionAmount transport = recurring("Transport", "5");
        due(canteen, transport);

        CreditDeductions.Applied applied = take();

        assertThat(applied.deductions()).containsExactly(canteen, transport);
        assertThat(applied.requested()).isEqualByComparingTo("15");
        assertThat(applied.applied()).isEqualByComparingTo("15");
        assertThat(applied.capped()).isFalse();
    }

    @Test
    void wagesBelowTheMinimumWage_leaveNothingToDeduct_andTheOneTimeDeductionStaysOwed() {
        DeductionAmount advance = oneTime("Advance", "500");
        due(advance);

        CreditDeductions.Applied applied = creditDeductions.take(ASSIGNMENT, WORKER, DATE, new BigDecimal("280"), FLOOR);
        creditDeductions.save(CREDIT, applied);

        assertThat(applied.applied()).isEqualByComparingTo("0");
        assertThat(applied.capped()).isTrue();
        assertThat(savedLines).isEmpty();
        // Not used up any more (plan §18 AX): the whole ₹500 is still owed and the next credit asks for it.
        verify(deductionLookup, never()).markFullyRecovered(any());
    }

    // ---- how far the walls reach, for a correction (plan §18 AS, Q13) -------------------------------------------

    @Test
    void maxAllowedOn_isTheMinimumWageWall_whenItIsTheLowerOne() {
        assertThat(creditDeductions.maxAllowedOn(DATE, WAGES, FLOOR)).isEqualByComparingTo("17.00");
        assertThat(creditDeductions.wallTextOn(DATE)).isEqualTo("minimum-wage/50%-of-wages wall");
        verifyNoInteractions(deductionLookup, lines);
    }

    @Test
    void maxAllowedOn_withTheMinimumWageWallOff_isTheFiftyPercentWall() {
        when(settings.getChoice(PayrollSettingKey.MIN_WAGE_WALL, DATE)).thenReturn("OFF");

        assertThat(creditDeductions.maxAllowedOn(DATE, WAGES, FLOOR)).isEqualByComparingTo("150");
        assertThat(creditDeductions.wallTextOn(DATE)).isEqualTo("50%-of-wages wall");
    }

    @Test
    void maxAllowedOn_isNeverBelowZero() {
        // Wages under the minimum wage, and a day that no longer pays anything (a correction to an absence).
        assertThat(creditDeductions.maxAllowedOn(DATE, new BigDecimal("280"), FLOOR)).isEqualByComparingTo("0");
        assertThat(creditDeductions.maxAllowedOn(DATE, BigDecimal.ZERO, BigDecimal.ZERO)).isEqualByComparingTo("0");
    }

    @Test
    void maxAllowedOn_isExactlyWhatTakeLetsThrough() {
        // The same arithmetic: what take applies is what was asked, cut to maxAllowedOn.
        BigDecimal[][] cases = {{new BigDecimal("300.00"), FLOOR}, {new BigDecimal("1000"), FLOOR},
                {new BigDecimal("123.456789"), new BigDecimal("100")}, {new BigDecimal("50"), FLOOR}};
        due(recurring("Canteen", "200"));
        for (BigDecimal[] c : cases) {
            CreditDeductions.Applied applied = creditDeductions.take(ASSIGNMENT, WORKER, DATE, c[0], c[1]);

            assertThat(applied.applied()).as("wages %s, floor %s", c[0], c[1])
                    .isEqualByComparingTo(applied.requested().min(creditDeductions.maxAllowedOn(DATE, c[0], c[1])));
            assertThat(applied.wallText()).isEqualTo(creditDeductions.wallTextOn(DATE));
        }
    }

    // ---- which deductions count ---------------------------------------------------------------------------------

    @Test
    void theAssignmentsDeductionsAreAskedFor_withTheWorkerAsASecondGuard() {
        due();

        take();

        verify(deductionLookup).dueFor(ASSIGNMENT, WORKER, DATE);
    }

    @Test
    void aRecurringDeductionAlreadyChargedOnTheDate_isSkipped() {
        DeductionAmount canteen = recurring("Canteen", "10");
        DeductionAmount transport = recurring("Transport", "5");
        due(canteen, transport);
        // A credit saved earlier the same day already charged it.
        when(lines.existsRecurringOn(canteen.deductionId(), DATE)).thenReturn(true);

        CreditDeductions.Applied applied = take();

        assertThat(applied.deductions()).containsExactly(transport);
        assertThat(applied.requested()).isEqualByComparingTo("5");
    }

    @Test
    void aOneTimeDeduction_isNotCheckedForAChargeThatDay_itIsSimplyOwedUntilRecovered() {
        DeductionAmount uniform = oneTime("Uniform", "12");
        due(uniform);

        CreditDeductions.Applied applied = take();

        assertThat(applied.deductions()).containsExactly(uniform);
        verify(lines, never()).existsRecurringOn(any(), any());
    }

    @Test
    void whenEveryDeductionIsSkipped_nothingIsApplied_andTheWallsAreNotRead() {
        DeductionAmount canteen = recurring("Canteen", "10");
        due(canteen);
        when(lines.existsRecurringOn(canteen.deductionId(), DATE)).thenReturn(true);

        assertThat(take()).isSameAs(CreditDeductions.Applied.NONE);
        verifyNoInteractions(settings);
    }

    @Test
    void noDeductionsDue_isNone() {
        due();

        CreditDeductions.Applied applied = take();
        creditDeductions.save(CREDIT, applied);

        assertThat(applied).isSameAs(CreditDeductions.Applied.NONE);
        assertThat(applied.capped()).isFalse();
        assertThat(savedLines).isEmpty();
        verifyNoInteractions(settings);
    }

    // ---- the lines and carry forward ----------------------------------------------------------------------------

    @Test
    void capped_eachLineIsCutInProportion_andTheLastTakesTheRemainder() {
        DeductionAmount canteen = recurring("Canteen", "100");
        DeductionAmount transport = recurring("Transport", "50");
        DeductionAmount uniform = oneTime("Uniform", "30");
        due(canteen, transport, uniform);

        CreditDeductions.Applied applied = take();     // ₹180 asked, ₹17.00 allowed
        creditDeductions.save(CREDIT, applied);

        assertThat(savedLines).extracting(PayrollCreditDeduction::getWorkerDeductionId)
                .containsExactly(canteen.deductionId(), transport.deductionId(), uniform.deductionId());
        assertThat(savedLines.get(0).getAmount()).isEqualByComparingTo("9.444444");   // 100 × 17 ÷ 180
        assertThat(savedLines.get(1).getAmount()).isEqualByComparingTo("4.722222");   // 50 × 17 ÷ 180
        assertThat(savedLines.get(2).getAmount()).isEqualByComparingTo("2.833334");   // what is left of 17
        assertThat(savedLines).allSatisfy(line -> assertThat(line.getPayrollCreditId()).isEqualTo(CREDIT));
        assertThat(savedLines.stream().map(PayrollCreditDeduction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(applied.applied());
        // The uniform got ₹2.833334 of the ₹30 it owed: the rest stays owed for the next credit.
        verify(deductionLookup, never()).markFullyRecovered(any());
    }

    @Test
    @DisplayName("One-time ₹200 on a ₹17.00 day: ₹17.00 taken, ₹183.00 still owed (carry forward), not marked")
    void aOneTimeDeductionCutByTheWalls_staysOwed() {
        DeductionAmount advance = oneTime("Advance", "200");
        due(advance);

        CreditDeductions.Applied applied = take();
        creditDeductions.save(CREDIT, applied);

        assertThat(savedLines).singleElement().satisfies(line -> {
            assertThat(line.getWorkerDeductionId()).isEqualTo(advance.deductionId());
            assertThat(line.getAmount()).isEqualByComparingTo("17.00");
        });
        verify(deductionLookup, never()).markFullyRecovered(any());
    }

    @Test
    @DisplayName("The rest of a one-time deduction that fits is taken in full, and the deduction is marked recovered")
    void theCreditThatTakesTheLastOfAOneTimeDeduction_marksItFullyRecovered() {
        DeductionAmount canteen = recurring("Canteen", "10");
        DeductionAmount advance = oneTime("Advance", "6.50");   // what is left of an earlier, larger amount
        due(canteen, advance);

        creditDeductions.save(CREDIT, take());

        assertThat(savedLines).extracting(PayrollCreditDeduction::getAmount)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("10"), new BigDecimal("6.50"));
        verify(deductionLookup).markFullyRecovered(advance.deductionId());
        verify(deductionLookup, never()).markFullyRecovered(canteen.deductionId());
    }

    @Test
    void notCapped_eachLineIsItsWholeAmount() {
        DeductionAmount canteen = recurring("Canteen", "10");
        DeductionAmount transport = recurring("Transport", "5");
        due(canteen, transport);

        creditDeductions.save(CREDIT, take());

        assertThat(savedLines).extracting(PayrollCreditDeduction::getAmount)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("10"), new BigDecimal("5"));
    }

    @Test
    void aLineThatRoundsToZero_isNotSaved() {
        DeductionAmount tiny = recurring("Tiny", "0.01");
        DeductionAmount big = recurring("Big", "100.00");
        // Only ₹0.000004 allowed: the tiny deduction's share (0.01 × 0.000004 ÷ 100.01) rounds to ₹0.000000.
        CreditDeductions.Applied applied = new CreditDeductions.Applied(List.of(tiny, big), new BigDecimal("100.01"),
                new BigDecimal("0.000004"), "minimum-wage/50%-of-wages wall");

        creditDeductions.save(CREDIT, applied);

        assertThat(savedLines).singleElement().satisfies(line -> {
            assertThat(line.getWorkerDeductionId()).isEqualTo(big.deductionId());
            assertThat(line.getAmount()).isEqualByComparingTo("0.000004");
        });
    }

    @Test
    @DisplayName("Four ₹0.000001 lines, ₹0.000002 allowed: shares that round up never push the last below zero")
    void allocate_sharesThatRoundUp_areTakenBackFromTheEarlierLines() {
        List<DeductionAmount> four = List.of(recurring("A", "0.000001"), recurring("B", "0.000001"),
                recurring("C", "0.000001"), recurring("D", "0.000001"));
        CreditDeductions.Applied applied = new CreditDeductions.Applied(four, new BigDecimal("0.000004"),
                new BigDecimal("0.000002"), "50%-of-wages wall");

        List<BigDecimal> shares = CreditDeductions.allocate(applied);

        assertThat(shares).allSatisfy(s -> assertThat(s.signum()).isGreaterThanOrEqualTo(0));
        assertThat(shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("0.000002");
    }

    @Test
    void allocate_alwaysAddsUpToTheApplied_andNoShareLeavesZeroToItsAmount() {
        Random random = new Random(20261229L);
        for (int run = 0; run < 2_000; run++) {
            int n = 1 + random.nextInt(5);
            List<DeductionAmount> list = new ArrayList<>();
            BigDecimal requested = BigDecimal.ZERO;
            for (int i = 0; i < n; i++) {
                // Amounts in micro-rupees from 1 to 50,000,000 (₹50), some tiny, so the rounding shows.
                long micros = random.nextBoolean() ? 1 + random.nextInt(20) : 1 + random.nextInt(50_000_000);
                BigDecimal amount = BigDecimal.valueOf(micros, 6);
                list.add(i % 2 == 0 ? recurring("R" + i, amount.toPlainString()) : oneTime("O" + i, amount.toPlainString()));
                requested = requested.add(amount);
            }
            long requestedMicros = requested.movePointRight(6).longValueExact();
            BigDecimal appliedAmount = BigDecimal.valueOf((long) (random.nextDouble() * requestedMicros), 6);
            CreditDeductions.Applied applied = new CreditDeductions.Applied(list, requested, appliedAmount, "wall");

            List<BigDecimal> shares = CreditDeductions.allocate(applied);

            assertThat(shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).as("run %d", run)
                    .isEqualByComparingTo(appliedAmount);
            for (int i = 0; i < n; i++) {
                assertThat(shares.get(i)).as("run %d, line %d", run, i)
                        .isBetween(BigDecimal.ZERO, list.get(i).amount());
            }
        }
    }

    // ---- forfeit --------------------------------------------------------------------------------------------------

    @Test
    void reopenAfterForfeit_handsTheForfeitedCreditsToTheLookup() {
        List<UUID> forfeited = List.of(id("held 1"), id("held 2"));

        creditDeductions.reopenAfterForfeit(forfeited);

        verify(deductionLookup).reopenAfterForfeit(forfeited);
    }
}
