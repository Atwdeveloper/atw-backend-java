package in.anytimework.atwbackend.wallet.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

/**
 * {@link WalletWithdrawal}: the moves a withdrawal can make and the two-person rule (wallet v1, build spec D8, D9).
 *
 * <ul>
 *   <li>The only moves: REQUESTED to PROCESSING, REJECTED or CANCELLED; PROCESSING to PAID or FAILED; PAID to
 *       RETURNED. Each records who and when. Every other move is refused with {@link IllegalStateException} and
 *       changes nothing.</li>
 *   <li>The admin who asked for a withdrawal can't move it on, except to cancel it. The status is checked first.</li>
 *   <li>Failed, returned and rejected need a reason of 1 to 500 characters; a cancel may have none. Paid needs the
 *       UTR.</li>
 *   <li>A request freezes the quote and a copy of the bank account; the reference is "WDR" and 7 digits.</li>
 * </ul>
 *
 * <p>The service checks the same rules first and answers with coded errors; these are the entity's backstops. Pure:
 * no Spring, no database. The withdrawal statuses, the bank copy and the quote (the parts a request freezes) are
 * checked at the end.</p>
 */
class WalletWithdrawalTest {

    private static final UUID WORKER = UUID.randomUUID();
    private static final UUID REQUESTER = UUID.randomUUID();
    private static final UUID PAYER = UUID.randomUUID();
    private static final Instant REQUESTED_AT = Instant.parse("2027-01-15T05:30:00Z");
    private static final Instant LATER = REQUESTED_AT.plusSeconds(3600);
    private static final String REFERENCE = "WDR0000012";
    private static final String UTR = "SBIN426512345678";
    private static final String REASON = "The bank says the account is closed";
    private static final BankSnapshot BANK = new BankSnapshot("Ramesh Kumar", "State Bank of India", "31234567890",
            "SBIN0001234");
    /** ₹1,000.00 out of Available, ₹10.00 of it the charge: the 5th withdrawal of a month with 4 free. */
    private static final WithdrawalQuote QUOTE = new WithdrawalQuote(new BigDecimal("1000.00"),
            new BigDecimal("10.00"), 5, 4);

    /** The moves, as the actions that make them. */
    enum Action {
        START_PROCESSING(WithdrawalStatus.REQUESTED),
        MARK_PAID(WithdrawalStatus.PROCESSING),
        MARK_FAILED(WithdrawalStatus.PROCESSING),
        MARK_RETURNED(WithdrawalStatus.PAID),
        REJECT(WithdrawalStatus.REQUESTED),
        CANCEL(WithdrawalStatus.REQUESTED);

        /** The only status this action moves a withdrawal from. */
        private final WithdrawalStatus from;

        Action(WithdrawalStatus from) {
            this.from = from;
        }

        /** Does the action as {@code adminId}, with the UTR or a reason where it needs one. */
        void by(WalletWithdrawal w, UUID adminId) {
            switch (this) {
                case START_PROCESSING -> w.startProcessing(adminId, LATER);
                case MARK_PAID -> w.markPaid(adminId, UTR, LATER);
                default -> withReason(w, adminId, REASON);
            }
        }

        /** Does an action that closes the withdrawal (failed, returned, reject, cancel) with this reason. */
        void withReason(WalletWithdrawal w, UUID adminId, String reason) {
            switch (this) {
                case MARK_FAILED -> w.markFailed(adminId, reason, LATER);
                case MARK_RETURNED -> w.markReturned(adminId, reason, LATER);
                case REJECT -> w.reject(adminId, reason, LATER);
                case CANCEL -> w.cancel(adminId, reason, LATER);
                default -> throw new UnsupportedOperationException(this + " takes no reason");
            }
        }
    }

    /** The allowed moves (build spec D8): every other pair is refused. */
    private static final Map<WithdrawalStatus, Set<Action>> ALLOWED = Map.of(
            WithdrawalStatus.REQUESTED, EnumSet.of(Action.START_PROCESSING, Action.REJECT, Action.CANCEL),
            WithdrawalStatus.PROCESSING, EnumSet.of(Action.MARK_PAID, Action.MARK_FAILED),
            WithdrawalStatus.PAID, EnumSet.of(Action.MARK_RETURNED));

    private static WalletWithdrawal requested() {
        return WalletWithdrawal.request(REFERENCE, WORKER, QUOTE, BANK, REQUESTER, REQUESTED_AT);
    }

    /** A withdrawal moved to {@code status} the allowed way, each step by the payer. */
    private static WalletWithdrawal in(WithdrawalStatus status) {
        WalletWithdrawal w = requested();
        switch (status) {
            case REQUESTED -> {
            }
            case PROCESSING -> w.startProcessing(PAYER, LATER);
            case PAID -> {
                w.startProcessing(PAYER, LATER);
                w.markPaid(PAYER, UTR, LATER);
            }
            case FAILED -> {
                w.startProcessing(PAYER, LATER);
                w.markFailed(PAYER, REASON, LATER);
            }
            case RETURNED -> {
                w.startProcessing(PAYER, LATER);
                w.markPaid(PAYER, UTR, LATER);
                w.markReturned(PAYER, REASON, LATER);
            }
            case REJECTED -> w.reject(PAYER, REASON, LATER);
            case CANCELLED -> w.cancel(PAYER, REASON, LATER);
        }
        assertThat(w.getStatus()).isEqualTo(status);
        return w;
    }

    /** Every field a move can change, to show a refused move changed none. */
    private record Moved(WithdrawalStatus status, UUID processingBy, Instant processingAt, UUID paidBy, Instant paidAt,
                         String utr, UUID closedBy, Instant closedAt, String closeReason) {

        static Moved of(WalletWithdrawal w) {
            return new Moved(w.getStatus(), w.getProcessingByAdminId(), w.getProcessingAt(), w.getPaidByAdminId(),
                    w.getPaidAt(), w.getUtr(), w.getClosedByAdminId(), w.getClosedAt(), w.getCloseReason());
        }
    }

    // ============================================================================================ the request

    @Test
    void aRequest_freezesTheQuoteAndTheBankAccount_andWaitsForFinance() {
        WalletWithdrawal w = requested();

        assertThat(w.getReferenceNumber()).isEqualTo(REFERENCE);
        assertThat(w.getWorkerId()).isEqualTo(WORKER);
        assertThat(w.getAmount()).isEqualTo(new BigDecimal("1000.00"));
        assertThat(w.getChargeAmount()).isEqualTo(new BigDecimal("10.00"));
        assertThat(w.getBankAmount()).isEqualTo(new BigDecimal("990.00"));
        assertThat(w.getMonthSequence()).isEqualTo(5);
        assertThat(w.getFreeCountAtRequest()).isEqualTo(4);
        assertThat(w.getBankAccountNumber()).isEqualTo("31234567890");
        assertThat(w.getBankAccountLast4()).isEqualTo("7890");
        assertThat(w.getBankIfsc()).isEqualTo("SBIN0001234");
        assertThat(w.getBankHolderName()).isEqualTo("Ramesh Kumar");
        assertThat(w.getBankName()).isEqualTo("State Bank of India");
        assertThat(w.getStatus()).isEqualTo(WithdrawalStatus.REQUESTED);
        assertThat(w.getRequestedVia()).isEqualTo(WithdrawalRequestedVia.ADMIN);
        assertThat(w.getPayoutMethod()).isEqualTo(PayoutMethod.MANUAL);
        assertThat(w.getRequestedByAdminId()).isEqualTo(REQUESTER);
        assertThat(w.getRequestedAt()).isEqualTo(REQUESTED_AT);
        assertThat(Moved.of(w)).isEqualTo(new Moved(WithdrawalStatus.REQUESTED, null, null, null, null, null, null,
                null, null));
    }

    @Test
    void aRequest_refusesAReferenceThatIsNotAWdrNumber_andAMissingPart() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                WalletWithdrawal.request("VAC0000012", WORKER, QUOTE, BANK, REQUESTER, REQUESTED_AT));
        assertThatIllegalArgumentException().as("longer than the column's 20 characters").isThrownBy(() ->
                WalletWithdrawal.request("WDR" + "1".repeat(18), WORKER, QUOTE, BANK, REQUESTER, REQUESTED_AT));

        assertThatNullPointerException().isThrownBy(() ->
                WalletWithdrawal.request(null, WORKER, QUOTE, BANK, REQUESTER, REQUESTED_AT));
        assertThatNullPointerException().isThrownBy(() ->
                WalletWithdrawal.request(REFERENCE, null, QUOTE, BANK, REQUESTER, REQUESTED_AT));
        assertThatNullPointerException().isThrownBy(() ->
                WalletWithdrawal.request(REFERENCE, WORKER, null, BANK, REQUESTER, REQUESTED_AT));
        assertThatNullPointerException().isThrownBy(() ->
                WalletWithdrawal.request(REFERENCE, WORKER, QUOTE, null, REQUESTER, REQUESTED_AT));
        assertThatNullPointerException().as("an admin request needs the admin").isThrownBy(() ->
                WalletWithdrawal.request(REFERENCE, WORKER, QUOTE, BANK, null, REQUESTED_AT));
        assertThatNullPointerException().isThrownBy(() ->
                WalletWithdrawal.request(REFERENCE, WORKER, QUOTE, BANK, REQUESTER, null));
    }

    @Test
    void theReference_isWdrAndSevenDigits() {
        assertThat(WalletWithdrawal.referenceNumberOf(1)).isEqualTo("WDR0000001");
        assertThat(WalletWithdrawal.referenceNumberOf(12)).isEqualTo("WDR0000012");
        assertThat(WalletWithdrawal.referenceNumberOf(9_999_999)).isEqualTo("WDR9999999");
        assertThat(WalletWithdrawal.referenceNumberOf(12_345_678)).as("it grows past 7 digits")
                .isEqualTo("WDR12345678");
        assertThatIllegalArgumentException().isThrownBy(() -> WalletWithdrawal.referenceNumberOf(0));
        assertThatIllegalArgumentException().isThrownBy(() -> WalletWithdrawal.referenceNumberOf(-1));
    }

    // ======================================================================================== the allowed moves

    @Test
    void takingItToTheBank_movesARequestedOneToProcessing_andRecordsWhoAndWhen() {
        WalletWithdrawal w = in(WithdrawalStatus.REQUESTED);

        w.startProcessing(PAYER, LATER);

        assertThat(Moved.of(w)).isEqualTo(new Moved(WithdrawalStatus.PROCESSING, PAYER, LATER, null, null, null, null,
                null, null));
    }

    @Test
    void markingItPaid_recordsTheUtrAndWhoPaid() {
        WalletWithdrawal w = in(WithdrawalStatus.PROCESSING);
        Instant paidAt = LATER.plusSeconds(60);

        w.markPaid(PAYER, UTR, paidAt);

        assertThat(Moved.of(w)).isEqualTo(new Moved(WithdrawalStatus.PAID, PAYER, LATER, PAYER, paidAt, UTR, null,
                null, null));
    }

    @Test
    void markingItFailed_closesIt_withTheReason() {
        WalletWithdrawal w = in(WithdrawalStatus.PROCESSING);
        Instant failedAt = LATER.plusSeconds(60);

        w.markFailed(PAYER, REASON, failedAt);

        assertThat(Moved.of(w)).isEqualTo(new Moved(WithdrawalStatus.FAILED, PAYER, LATER, null, null, null, PAYER,
                failedAt, REASON));
    }

    @Test
    void markingItReturned_closesAPaidOne_andKeepsThePaymentOnIt() {
        WalletWithdrawal w = in(WithdrawalStatus.PAID);
        Instant returnedAt = LATER.plusSeconds(60);

        w.markReturned(PAYER, REASON, returnedAt);

        assertThat(Moved.of(w)).isEqualTo(new Moved(WithdrawalStatus.RETURNED, PAYER, LATER, PAYER, LATER, UTR, PAYER,
                returnedAt, REASON));
    }

    @Test
    void rejecting_closesARequestedOne_withTheReason() {
        WalletWithdrawal w = in(WithdrawalStatus.REQUESTED);

        w.reject(PAYER, REASON, LATER);

        assertThat(Moved.of(w)).isEqualTo(new Moved(WithdrawalStatus.REJECTED, null, null, null, null, null, PAYER,
                LATER, REASON));
    }

    @Test
    void cancelling_closesARequestedOne_withOrWithoutAReason() {
        WalletWithdrawal withReason = in(WithdrawalStatus.REQUESTED);
        withReason.cancel(PAYER, REASON, LATER);
        assertThat(Moved.of(withReason)).isEqualTo(new Moved(WithdrawalStatus.CANCELLED, null, null, null, null, null,
                PAYER, LATER, REASON));

        WalletWithdrawal without = in(WithdrawalStatus.REQUESTED);
        without.cancel(PAYER, null, LATER);
        assertThat(Moved.of(without)).isEqualTo(new Moved(WithdrawalStatus.CANCELLED, null, null, null, null, null,
                PAYER, LATER, null));
    }

    // ======================================================================================== the refused moves

    static Stream<Arguments> refusedMoves() {
        List<Arguments> moves = new ArrayList<>();
        for (WithdrawalStatus status : WithdrawalStatus.values()) {
            for (Action action : Action.values()) {
                if (!ALLOWED.getOrDefault(status, Set.of()).contains(action)) {
                    moves.add(Arguments.of(status, action));
                }
            }
        }
        return moves.stream();
    }

    /** 36 pairs: every status times every action, less the 6 allowed moves. */
    @Test
    void everyPairButTheSixAllowedMoves_isRefused() {
        assertThat(refusedMoves()).hasSize(WithdrawalStatus.values().length * Action.values().length - 6);
    }

    @ParameterizedTest(name = "{1} on a {0} withdrawal is refused")
    @MethodSource("refusedMoves")
    void aMoveFromAnyOtherStatus_isRefused_andChangesNothing(WithdrawalStatus status, Action action) {
        WalletWithdrawal w = in(status);
        Moved before = Moved.of(w);

        assertThatIllegalStateException().isThrownBy(() -> action.by(w, PAYER))
                .withMessageContaining("only a " + action.from + " one can");
        assertThat(Moved.of(w)).isEqualTo(before);
    }

    // ===================================================================================== the two-person rule

    @ParameterizedTest(name = "the requester can't {0}")
    @EnumSource(value = Action.class, names = {"START_PROCESSING", "MARK_PAID", "MARK_FAILED", "MARK_RETURNED",
            "REJECT"})
    void theAdminWhoAskedForIt_canNeverMoveItOn(Action action) {
        WalletWithdrawal w = in(action.from);
        Moved before = Moved.of(w);

        assertThatIllegalStateException().isThrownBy(() -> action.by(w, REQUESTER))
                .withMessageContaining("another admin must");
        assertThat(Moved.of(w)).isEqualTo(before);
    }

    @Test
    void theAdminWhoAskedForIt_mayCancelIt() {
        WalletWithdrawal w = in(WithdrawalStatus.REQUESTED);

        w.cancel(REQUESTER, null, LATER);

        assertThat(w.getStatus()).isEqualTo(WithdrawalStatus.CANCELLED);
        assertThat(w.getClosedByAdminId()).isEqualTo(REQUESTER);
    }

    /** The requester marking a requested withdrawal paid hears about the status, not about who they are. */
    @Test
    void theStatus_isCheckedBeforeTheRequester() {
        WalletWithdrawal w = in(WithdrawalStatus.REQUESTED);

        assertThatIllegalStateException().isThrownBy(() -> w.markPaid(REQUESTER, UTR, LATER))
                .withMessageContaining("only a PROCESSING one can");
    }

    @ParameterizedTest(name = "{0} needs the acting admin")
    @EnumSource(Action.class)
    void everyMove_needsTheActingAdmin(Action action) {
        WalletWithdrawal w = in(action.from);
        Moved before = Moved.of(w);

        assertThatNullPointerException().isThrownBy(() -> action.by(w, null));
        assertThat(Moved.of(w)).isEqualTo(before);
    }

    // ======================================================================================= reasons and the UTR

    @ParameterizedTest(name = "{0} needs a reason of 1 to 500 characters")
    @EnumSource(value = Action.class, names = {"MARK_FAILED", "MARK_RETURNED", "REJECT"})
    void failedReturnedAndRejected_needAReason(Action action) {
        for (String missing : Arrays.asList(null, "", "   ", "x".repeat(WalletWithdrawal.REASON_MAX_LENGTH + 1))) {
            WalletWithdrawal w = in(action.from);
            Moved before = Moved.of(w);

            assertThatIllegalArgumentException().as("reason %s", missing)
                    .isThrownBy(() -> action.withReason(w, PAYER, missing));
            assertThat(Moved.of(w)).isEqualTo(before);
        }

        WalletWithdrawal w = in(action.from);
        action.withReason(w, PAYER, "x".repeat(WalletWithdrawal.REASON_MAX_LENGTH));
        assertThat(w.getCloseReason()).hasSize(WalletWithdrawal.REASON_MAX_LENGTH);
    }

    @Test
    void aCancel_takesNoReasonOrOneOf1To500Characters() {
        for (String bad : Arrays.asList("", "   ", "x".repeat(WalletWithdrawal.REASON_MAX_LENGTH + 1))) {
            WalletWithdrawal w = in(WithdrawalStatus.REQUESTED);

            assertThatIllegalArgumentException().isThrownBy(() -> w.cancel(PAYER, bad, LATER));
            assertThat(w.getStatus()).isEqualTo(WithdrawalStatus.REQUESTED);
        }

        WalletWithdrawal w = in(WithdrawalStatus.REQUESTED);
        w.cancel(PAYER, "x".repeat(WalletWithdrawal.REASON_MAX_LENGTH), LATER);
        assertThat(w.getCloseReason()).hasSize(WalletWithdrawal.REASON_MAX_LENGTH);
    }

    @Test
    void markingItPaid_needsTheUtr() {
        for (String missing : Arrays.asList(null, "", "  ")) {
            WalletWithdrawal w = in(WithdrawalStatus.PROCESSING);
            Moved before = Moved.of(w);

            assertThatIllegalArgumentException().isThrownBy(() -> w.markPaid(PAYER, missing, LATER));
            assertThat(Moved.of(w)).isEqualTo(before);
        }
    }

    // ============================================================================ the statuses, the bank, the quote

    @Test
    void onlyRequestedAndProcessing_areOpen() {
        assertThat(EnumSet.allOf(WithdrawalStatus.class).stream().filter(WithdrawalStatus::isOpen))
                .containsExactlyInAnyOrder(WithdrawalStatus.REQUESTED, WithdrawalStatus.PROCESSING);
        assertThat(WithdrawalStatus.openStatuses())
                .containsExactlyInAnyOrder(WithdrawalStatus.REQUESTED, WithdrawalStatus.PROCESSING);
    }

    @Test
    void requestedProcessingAndPaid_countAgainstTheBalance_andTheRestGiveTheMoneyBack() {
        assertThat(EnumSet.allOf(WithdrawalStatus.class).stream().filter(WithdrawalStatus::countsAgainstBalance))
                .containsExactlyInAnyOrder(WithdrawalStatus.REQUESTED, WithdrawalStatus.PROCESSING,
                        WithdrawalStatus.PAID);
    }

    @Test
    void theOpenStatuses_areANewSetEachTime() {
        Set<WithdrawalStatus> mine = WithdrawalStatus.openStatuses();
        mine.add(WithdrawalStatus.PAID);

        assertThat(WithdrawalStatus.openStatuses()).doesNotContain(WithdrawalStatus.PAID);
    }

    @Test
    void eachStatus_hasALabelInPlainWords() {
        assertThat(Arrays.stream(WithdrawalStatus.values()).map(WithdrawalStatus::label))
                .containsExactly("Requested", "Processing", "Paid", "Failed", "Returned", "Rejected", "Cancelled");
    }

    @Test
    void theBankCopy_isStripped_andItsLastFourCharactersLeaveSpacesOut() {
        BankSnapshot bank = new BankSnapshot("  Ramesh Kumar ", "   ", " 3123 4567 7890 ", " SBIN0001234 ");

        assertThat(bank.accountHolderName()).isEqualTo("Ramesh Kumar");
        assertThat(bank.bankName()).as("a blank bank name is none").isNull();
        assertThat(bank.accountNumber()).isEqualTo("3123 4567 7890");
        assertThat(bank.ifscCode()).isEqualTo("SBIN0001234");
        assertThat(bank.accountLast4()).isEqualTo("7890");
        assertThat(BankSnapshot.lastFourOf("123")).as("a short number is shown whole").isEqualTo("123");
        assertThat(BankSnapshot.lastFourOf(null)).isNull();
        assertThat(BankSnapshot.lastFourOf("  ")).isNull();
    }

    @Test
    void theBankCopy_needsTheHolderTheNumberAndTheIfsc() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new BankSnapshot(null, "SBI", "31234567890", "SBIN0001234"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new BankSnapshot("Ramesh Kumar", "SBI", "  ", "SBIN0001234"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new BankSnapshot("Ramesh Kumar", "SBI", "31234567890", ""));
        assertThatIllegalArgumentException().as("an IFSC is at most 15 characters").isThrownBy(() ->
                new BankSnapshot("Ramesh Kumar", "SBI", "31234567890", "SBIN00012345678X"));
        assertThatIllegalArgumentException().as("a holder name is at most 150 characters").isThrownBy(() ->
                new BankSnapshot("R".repeat(151), "SBI", "31234567890", "SBIN0001234"));
    }

    /** A bank copy never puts the account number or the holder's name in a log. */
    @Test
    void theBankCopy_masksEveryFieldWhenPrinted() {
        assertThat(BANK.toString())
                .doesNotContain("31234567890")
                .doesNotContain("Ramesh")
                .doesNotContain("SBIN0001234")
                .contains("7890");
    }

    @Test
    void theQuote_keepsTwoDecimals_andWhatTheBankGetsIsTheAmountLessTheCharge() {
        WithdrawalQuote quote = new WithdrawalQuote(new BigDecimal("500"), new BigDecimal("0"), 1, 4);

        assertThat(quote.amount()).isEqualTo(new BigDecimal("500.00"));
        assertThat(quote.chargeAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(quote.bankAmount()).isEqualTo(new BigDecimal("500.00"));
        assertThat(quote.chargeApplies()).isFalse();
        assertThat(QUOTE.bankAmount()).isEqualTo(new BigDecimal("990.00"));
        assertThat(QUOTE.chargeApplies()).isTrue();
    }

    @Test
    void theQuote_refusesWhatCanNeverBeRight() {
        BigDecimal ten = new BigDecimal("10.00");
        assertThatIllegalArgumentException().as("3 decimals").isThrownBy(() ->
                new WithdrawalQuote(new BigDecimal("10.005"), BigDecimal.ZERO, 1, 4));
        assertThatIllegalArgumentException().as("13 digits before the point").isThrownBy(() ->
                new WithdrawalQuote(new BigDecimal("1000000000000.00"), BigDecimal.ZERO, 1, 4));
        assertThatIllegalArgumentException().as("nothing to withdraw").isThrownBy(() ->
                new WithdrawalQuote(new BigDecimal("0.00"), BigDecimal.ZERO, 1, 4));
        assertThatIllegalArgumentException().as("a negative charge").isThrownBy(() ->
                new WithdrawalQuote(ten, new BigDecimal("-1.00"), 1, 4));
        assertThatIllegalArgumentException().as("nothing left for the bank").isThrownBy(() ->
                new WithdrawalQuote(ten, ten, 1, 4));
        assertThatIllegalArgumentException().as("the month's places start at 1").isThrownBy(() ->
                new WithdrawalQuote(ten, BigDecimal.ZERO, 0, 4));
        assertThatIllegalArgumentException().as("a negative free count").isThrownBy(() ->
                new WithdrawalQuote(ten, BigDecimal.ZERO, 1, -1));
    }
}
