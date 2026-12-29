package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import in.anytimework.atwbackend.wallet.domain.WalletSettingRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.wallet.domain.WalletSettingKey.EXTRA_WITHDRAWAL_CHARGE;
import static in.anytimework.atwbackend.wallet.domain.WalletSettingKey.FREE_WITHDRAWALS_PER_MONTH;
import static in.anytimework.atwbackend.wallet.domain.WalletSettingKey.MIN_WITHDRAWAL_AMOUNT;
import static in.anytimework.atwbackend.wallet.domain.WalletSettingStatus.ACTIVE;
import static in.anytimework.atwbackend.wallet.domain.WalletSettingStatus.CANCELLED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Wallet settings against the real database after V99 (wallet v1, build spec D16): the three seeded starting values,
 * scheduling and cancelling a change with every rule and text, the history, the list as of a date, and the rules a
 * withdrawal reads ({@link WalletSettingReader}), with its 500 when a value is missing.
 *
 * <p>{@code @Transactional}: every test rolls back, so the seeded rows are all each test sees and no row is left
 * behind. The "saves nothing" and history checks look only at this class's reason and at a test's own dates, so a row
 * that another test commits meanwhile (the wallet flow tests commit rules dated 2300) can't change them. No admin is
 * signed in, so JPA auditing records {@code "system"} as who made and cancelled each change.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class WalletSettingServiceIntegrationTest {

    private static final String REASON = "Integration test";
    private static final LocalDate SEEDED_FROM = LocalDate.of(2026, 1, 1);
    private static final String SEED_REASON_MINIMUM =
            "Starting value (wallet v1 plan §6): no real minimum until an admin sets one";
    private static final String SEED_REASON_OWNER = "Starting value (wallet v1 plan §6, owner decision of 29 Dec 2026)";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);

    @Autowired
    private WalletSettingService service;
    @Autowired
    private WalletSettingReader reader;
    @Autowired
    private WalletSettingRepository rows;
    @Autowired
    private Clock clock;

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private static String date(LocalDate date) {
        return DATE.format(date);
    }

    private static WalletSettingChangeCommand change(WalletSettingKey key, String value, LocalDate from, String reason) {
        return new WalletSettingChangeCommand(key, value == null ? null : new BigDecimal(value), from, reason);
    }

    private WalletSettingChangeResult schedule(WalletSettingKey key, String value, LocalDate from) {
        return service.schedule(change(key, value, from, REASON));
    }

    private BusinessRuleException refused(WalletSettingChangeCommand command) {
        Throwable thrown = catchThrowable(() -> service.schedule(command));
        assertThat(thrown).isInstanceOf(BusinessRuleException.class);
        return (BusinessRuleException) thrown;
    }

    /** Schedules {@code value} from a future date with a reason, so the value is the one problem; returns its text. */
    private String refusedValue(WalletSettingKey key, String value) {
        BusinessRuleException ex = refused(change(key, value, today().plusDays(3), REASON));
        assertThat(ex.getFieldErrors()).singleElement().satisfies(problem -> {
            assertThat(problem.field()).isEqualTo("value");
            assertThat(problem.message()).isEqualTo(ex.getMessage());
        });
        return ex.getMessage();
    }

    /** The rows of one key in a list, in list order. */
    private static List<WalletSettingView> rowsOf(List<WalletSettingView> list, WalletSettingKey key) {
        return list.stream().filter(view -> view.key() == key).toList();
    }

    /**
     * How many settings rows carry this class's {@link #REASON}: the only rows its calls could save. Read through JPA,
     * so a pending insert is flushed first. Rows another test commits meanwhile have another reason, so they never
     * change the number.
     */
    private long rowsWithThisClassesReason() {
        return Arrays.stream(WalletSettingKey.values())
                .flatMap(key -> rows.findBySettingKeyOrderByEffectiveFromDescCreatedAtDesc(key).stream())
                .filter(row -> REASON.equals(row.getReason()))
                .count();
    }

    /** One key's history, newest first, with only the rows of these dates: the dates a test itself uses. */
    private List<WalletSettingView> historyOn(WalletSettingKey key, LocalDate... dates) {
        Set<LocalDate> wanted = Set.copyOf(Arrays.asList(dates));
        return service.history(key).stream().filter(view -> wanted.contains(view.effectiveFrom())).toList();
    }

    // ============================================================================================== V99 seeds

    @Test
    void list_showsTheThreeStartingValues_inForceToday_inScreenOrder() {
        List<WalletSettingView> list = service.list(null);

        assertThat(list).extracting(WalletSettingView::key).containsExactly(WalletSettingKey.values());
        assertThat(list).allSatisfy(view -> {
            assertThat(view.inForce()).as(view.key() + " is in force today").isTrue();
            assertThat(view.upcoming()).isFalse();
            assertThat(view.effectiveFrom()).isEqualTo(SEEDED_FROM);
            assertThat(view.status()).isEqualTo(ACTIVE);
            assertThat(view.createdBy()).isEqualTo(ActorRef.SYSTEM);
            assertThat(view.cancelledBy()).isNull();
            assertThat(view.cancelledAt()).isNull();
        });
        // Rupees keep 2 decimals and a count has none.
        assertThat(list).extracting(WalletSettingView::value, WalletSettingView::reason).containsExactly(
                tuple(new BigDecimal("1.00"), SEED_REASON_MINIMUM),
                tuple(new BigDecimal("4"), SEED_REASON_OWNER),
                tuple(new BigDecimal("0.00"), SEED_REASON_OWNER));
    }

    @Test
    void list_asOfADayBeforeTheStartingValues_showsThemAsUpcoming() {
        List<WalletSettingView> list = service.list(SEEDED_FROM.minusDays(1));

        assertThat(list).extracting(WalletSettingView::key, WalletSettingView::effectiveFrom, WalletSettingView::inForce,
                WalletSettingView::upcoming).containsExactly(
                tuple(MIN_WITHDRAWAL_AMOUNT, SEEDED_FROM, false, true),
                tuple(FREE_WITHDRAWALS_PER_MONTH, SEEDED_FROM, false, true),
                tuple(EXTRA_WITHDRAWAL_CHARGE, SEEDED_FROM, false, true));
    }

    // ============================================================================================== schedule

    @Test
    void schedule_addsAFutureValue_theCurrentOneStays_andTheRulesFollowTheDate() {
        LocalDate from = today().plusDays(3);

        WalletSettingChangeResult result = schedule(MIN_WITHDRAWAL_AMOUNT, "100", from);

        assertThat(result.message()).isEqualTo("Minimum withdrawal changes to ₹100.00 from " + date(from)
                + ". Until then the current value stays.");
        assertThat(result.warnings()).isEmpty();
        assertThat(result.setting()).satisfies(row -> {
            assertThat(row.key()).isEqualTo(MIN_WITHDRAWAL_AMOUNT);
            assertThat(row.value()).isEqualTo(new BigDecimal("100.00"));
            assertThat(row.effectiveFrom()).isEqualTo(from);
            assertThat(row.reason()).isEqualTo(REASON);
            assertThat(row.status()).isEqualTo(ACTIVE);
            assertThat(row.inForce()).isFalse();
            assertThat(row.upcoming()).isTrue();
            assertThat(row.createdBy()).isEqualTo(ActorRef.SYSTEM);
            assertThat(row.createdAt()).isNotNull();
        });
        assertThat(rowsOf(service.list(null), MIN_WITHDRAWAL_AMOUNT))
                .extracting(WalletSettingView::value, WalletSettingView::inForce, WalletSettingView::upcoming)
                .containsExactly(tuple(new BigDecimal("1.00"), true, false), tuple(new BigDecimal("100.00"), false, true));
        assertThat(rowsOf(service.list(from), MIN_WITHDRAWAL_AMOUNT)).as("asOf shows the value in force on that date")
                .extracting(WalletSettingView::value, WalletSettingView::inForce)
                .containsExactly(tuple(new BigDecimal("100.00"), true));
        assertThat(reader.rulesOn(from.minusDays(1)).minimumAmount()).isEqualTo(new BigDecimal("1.00"));
        assertThat(reader.rulesOn(from).minimumAmount()).isEqualTo(new BigDecimal("100.00"));
        assertThat(historyOn(MIN_WITHDRAWAL_AMOUNT, from, SEEDED_FROM)).extracting(WalletSettingView::effectiveFrom)
                .containsExactly(from, SEEDED_FROM);
    }

    @Test
    void schedule_refusesWithTheScreensTexts_oneProblemAtATime() {
        LocalDate from = today().plusDays(3);

        assertThat(refused(change(MIN_WITHDRAWAL_AMOUNT, "50", from, " \u00a0 \t")).getFieldErrors())
                .extracting(ApiError.FieldError::field, ApiError.FieldError::message)
                .containsExactly(tuple("reason", "Reason is required."));
        assertThat(refused(change(MIN_WITHDRAWAL_AMOUNT, "50", today(), REASON))).hasMessage("Pick a future date.");
        assertThat(refused(change(MIN_WITHDRAWAL_AMOUNT, "50", null, REASON))).hasMessage("Pick a future date.");
        assertThat(refused(change(FREE_WITHDRAWALS_PER_MONTH, "4.00", from, REASON)).getFieldErrors())
                .as("compared by value, so 4.00 is the 4 in force")
                .extracting(ApiError.FieldError::field, ApiError.FieldError::message)
                .containsExactly(tuple("value", "That is already the value on " + date(from) + "."));
        assertThat(refused(change(EXTRA_WITHDRAWAL_CHARGE, "0", from, REASON)))
                .hasMessage("That is already the value on " + date(from) + ".");
    }

    @Test
    void schedule_collectsEveryProblem_underTheSummaryHeadline() {
        BusinessRuleException ex = refused(change(EXTRA_WITHDRAWAL_CHARGE, "-1", today().minusDays(1), null));

        assertThat(ex).hasMessage("The change has 3 problems. Fix them and try again.");
        assertThat(ex.getFieldErrors()).extracting(ApiError.FieldError::field)
                .containsExactly("reason", "effectiveFrom", "value");
        assertThat(ex.getStatus().value()).isEqualTo(422);
        assertThat(ex.getCode()).isEqualTo("BUSINESS_RULE_VIOLATION");
    }

    @Test
    void schedule_refusesAValueOutsideTheLimits_withTooManyDecimals_orNotWhole_andSavesNothing() {
        long before = rowsWithThisClassesReason();

        assertThat(refusedValue(MIN_WITHDRAWAL_AMOUNT, "0"))
                .isEqualTo("Minimum withdrawal must be between ₹0.01 and ₹1,00,000.00.");
        assertThat(refusedValue(MIN_WITHDRAWAL_AMOUNT, "100000.01"))
                .isEqualTo("Minimum withdrawal must be between ₹0.01 and ₹1,00,000.00.");
        assertThat(refusedValue(MIN_WITHDRAWAL_AMOUNT, "10.005"))
                .isEqualTo("Minimum withdrawal can have at most 2 decimals.");
        assertThat(refusedValue(FREE_WITHDRAWALS_PER_MONTH, "1.5"))
                .isEqualTo("Free withdrawals per month must be a whole number.");
        assertThat(refusedValue(FREE_WITHDRAWALS_PER_MONTH, "101"))
                .isEqualTo("Free withdrawals per month must be between 0 and 100.");
        assertThat(refusedValue(FREE_WITHDRAWALS_PER_MONTH, "-1"))
                .isEqualTo("Free withdrawals per month must be between 0 and 100.");
        assertThat(refusedValue(EXTRA_WITHDRAWAL_CHARGE, "10000.01"))
                .isEqualTo("Charge per extra withdrawal must be between ₹0.00 and ₹10,000.00.");
        assertThat(refusedValue(EXTRA_WITHDRAWAL_CHARGE, "-0.01"))
                .isEqualTo("Charge per extra withdrawal must be between ₹0.00 and ₹10,000.00.");
        assertThat(refusedValue(EXTRA_WITHDRAWAL_CHARGE, null)).isEqualTo("Enter a valid number.");
        assertThat(rowsWithThisClassesReason()).as("nothing saved").isEqualTo(before);
    }

    @Test
    void schedule_acceptsBothEndsOfEachLimit_andKeepsTheKeysDecimals() {
        LocalDate d1 = today().plusDays(3);
        LocalDate d2 = today().plusDays(4);

        assertThat(schedule(MIN_WITHDRAWAL_AMOUNT, "0.01", d1).setting().value()).isEqualTo(new BigDecimal("0.01"));
        assertThat(schedule(MIN_WITHDRAWAL_AMOUNT, "100000", d2).setting().value())
                .isEqualTo(new BigDecimal("100000.00"));
        assertThat(schedule(FREE_WITHDRAWALS_PER_MONTH, "0", d1).setting().value()).isEqualTo(new BigDecimal("0"));
        assertThat(schedule(FREE_WITHDRAWALS_PER_MONTH, "100.00", d2).setting().value())
                .as("a whole number written with zeros").isEqualTo(new BigDecimal("100"));
        assertThat(schedule(EXTRA_WITHDRAWAL_CHARGE, "10000", d1).setting().value())
                .isEqualTo(new BigDecimal("10000.00"));
        assertThat(schedule(EXTRA_WITHDRAWAL_CHARGE, "2.5", d2).setting().value()).isEqualTo(new BigDecimal("2.50"));

        assertThat(reader.rulesOn(d1)).isEqualTo(
                new WithdrawalRules(d1, new BigDecimal("0.01"), 0, new BigDecimal("10000.00")));
        assertThat(reader.rulesOn(d2)).isEqualTo(
                new WithdrawalRules(d2, new BigDecimal("100000.00"), 100, new BigDecimal("2.50")));
    }

    @Test
    void schedule_allowsOneLiveChangePerDate() {
        LocalDate from = today().plusDays(5);
        schedule(EXTRA_WITHDRAWAL_CHARGE, "5", from);

        BusinessRuleException ex = refused(change(EXTRA_WITHDRAWAL_CHARGE, "6", from, REASON));

        assertThat(ex).hasMessage("A change from " + date(from) + " is already scheduled. Cancel it first.");
        assertThat(ex.getFieldErrors()).extracting(ApiError.FieldError::field).containsExactly("effectiveFrom");
    }

    @Test
    void schedule_savesTheReasonTrimmed_withOneSpaceBetweenWords() {
        WalletSettingChangeResult result = service.schedule(change(MIN_WITHDRAWAL_AMOUNT, "20", today().plusDays(3),
                "  Bank\u00a0 charges \t went up  "));

        assertThat(result.setting().reason()).isEqualTo("Bank charges went up");
    }

    // ============================================================================================== cancel

    @Test
    void cancel_aFutureChange_keepsItAsCancelled_freesTheDate_andWarnsAboutLaterOnes() {
        LocalDate d1 = today().plusDays(3);
        LocalDate d2 = today().plusDays(9);
        UUID first = schedule(FREE_WITHDRAWALS_PER_MONTH, "5", d1).setting().id();
        schedule(FREE_WITHDRAWALS_PER_MONTH, "6", d2);

        WalletSettingChangeResult result = service.cancel(first);

        assertThat(result.message()).isEqualTo("Scheduled change cancelled.");
        assertThat(result.warnings()).containsExactly("The later change from " + date(d2)
                + " was scheduled while this one was, so check that it still makes sense.");
        assertThat(result.setting()).satisfies(row -> {
            assertThat(row.id()).isEqualTo(first);
            assertThat(row.status()).isEqualTo(CANCELLED);
            assertThat(row.cancelledBy()).isEqualTo(ActorRef.SYSTEM);
            assertThat(row.cancelledAt()).isNotNull();
            assertThat(row.inForce()).isFalse();
            assertThat(row.upcoming()).isFalse();
        });
        assertThat(historyOn(FREE_WITHDRAWALS_PER_MONTH, d2, d1, SEEDED_FROM))
                .extracting(WalletSettingView::effectiveFrom, WalletSettingView::status)
                .containsExactly(tuple(d2, ACTIVE), tuple(d1, CANCELLED), tuple(SEEDED_FROM, ACTIVE));
        assertThat(rowsOf(service.list(null), FREE_WITHDRAWALS_PER_MONTH)).extracting(WalletSettingView::effectiveFrom)
                .as("a cancelled change is not listed").containsExactly(SEEDED_FROM, d2);
        assertThat(reader.rulesOn(d1).freePerMonth()).isEqualTo(4);

        schedule(FREE_WITHDRAWALS_PER_MONTH, "7", d1);
        assertThat(reader.rulesOn(d1).freePerMonth()).as("the date is free again").isEqualTo(7);
        assertThatThrownBy(() -> service.cancel(first)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("This change was already cancelled.");
    }

    @Test
    void cancel_refusesAValueInForce_andAnUnknownId() {
        UUID inForce = rowsOf(service.list(null), MIN_WITHDRAWAL_AMOUNT).get(0).id();

        assertThatThrownBy(() -> service.cancel(inForce)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("This value is in force since 01-Jan-2026. A value in force can't be cancelled; schedule "
                        + "a new change instead.");
        assertThatThrownBy(() -> service.cancel(UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Wallet setting change not found");
    }

    // ============================================================================================== history

    @Test
    void history_marksTheValueInForceToday_andTheUpcomingChange() {
        LocalDate from = today().plusDays(3);
        schedule(EXTRA_WITHDRAWAL_CHARGE, "10", from);

        assertThat(historyOn(EXTRA_WITHDRAWAL_CHARGE, from, SEEDED_FROM))
                .extracting(WalletSettingView::effectiveFrom, WalletSettingView::value, WalletSettingView::inForce,
                        WalletSettingView::upcoming)
                .containsExactly(tuple(from, new BigDecimal("10.00"), false, true),
                        tuple(SEEDED_FROM, new BigDecimal("0.00"), true, false));
    }

    // ============================================================================================== the reader

    @Test
    void theReader_givesTheRulesInForce_andA500WhenAValueIsMissing() {
        assertThat(reader.rulesOn(today()))
                .isEqualTo(new WithdrawalRules(today(), new BigDecimal("1.00"), 4, new BigDecimal("0.00")));

        Throwable thrown = catchThrowable(() -> reader.rulesOn(SEEDED_FROM.minusDays(1)));

        assertThat(thrown).isInstanceOf(WalletException.class)
                .hasMessage("No value for the wallet setting Minimum withdrawal on 31-Dec-2025.");
        WalletException ex = (WalletException) thrown;
        assertThat(ex.getCode()).isEqualTo(WalletException.WALLET_SETTING_NOT_CONFIGURED);
        assertThat(ex.getStatus().value()).isEqualTo(500);
    }
}
