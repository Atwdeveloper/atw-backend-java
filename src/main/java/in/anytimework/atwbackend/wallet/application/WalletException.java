package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * A wallet failure with its own error code (wallet v1, build spec D19), so the screen can show a clear message and
 * react to the code instead of a generic rule failure. Amounts print like {@code ₹1,234.50} and dates like
 * {@code 01-Jan-2026}.
 *
 * <ul>
 *   <li>{@code WITHDRAWAL_ALREADY_OPEN} (409): the worker already has a withdrawal that is requested or being
 *       processed.</li>
 *   <li>{@code BELOW_MINIMUM_WITHDRAWAL} (422): the amount is below the Minimum withdrawal setting.</li>
 *   <li>{@code INSUFFICIENT_BALANCE} (422): the amount is more than the worker's Available.</li>
 *   <li>{@code BANK_NOT_VERIFIED} (422): the worker has no saved and verified bank account to pay.</li>
 *   <li>{@code AMOUNT_NOT_ENOUGH_FOR_CHARGE} (422): after the charge nothing would be left to send.</li>
 *   <li>{@code SAME_ADMIN_NOT_ALLOWED} (422): the admin who requested a withdrawal tried a step another admin must do
 *       (two-person rule).</li>
 *   <li>{@code DUPLICATE_UTR} (409): the bank's reference is already recorded on another withdrawal.</li>
 *   <li>{@code CORRECTION_MAKES_BALANCE_NEGATIVE} (422, slice 3): an admin's attendance correction would take back
 *       pay already released and leave the worker's Available below zero (or further below it). Nothing is saved; it
 *       can be approved once the worker's Available covers it.</li>
 *   <li>{@code WALLET_SETTING_NOT_CONFIGURED} (500): a wallet setting has no value on the date a withdrawal needs it.
 *       A server error, not a rule: the starting values are seeded by V99 and a value in force can't be cancelled, so
 *       this means the data is broken. {@code GlobalExceptionHandler} doesn't log application exceptions, so the
 *       code that throws it logs it first ({@link WalletSettingReader}).</li>
 * </ul>
 */
public class WalletException extends ApplicationException {

    public static final String WITHDRAWAL_ALREADY_OPEN = "WITHDRAWAL_ALREADY_OPEN";
    public static final String BELOW_MINIMUM_WITHDRAWAL = "BELOW_MINIMUM_WITHDRAWAL";
    public static final String INSUFFICIENT_BALANCE = "INSUFFICIENT_BALANCE";
    public static final String BANK_NOT_VERIFIED = "BANK_NOT_VERIFIED";
    public static final String AMOUNT_NOT_ENOUGH_FOR_CHARGE = "AMOUNT_NOT_ENOUGH_FOR_CHARGE";
    public static final String SAME_ADMIN_NOT_ALLOWED = "SAME_ADMIN_NOT_ALLOWED";
    public static final String DUPLICATE_UTR = "DUPLICATE_UTR";
    public static final String WALLET_SETTING_NOT_CONFIGURED = "WALLET_SETTING_NOT_CONFIGURED";
    public static final String CORRECTION_MAKES_BALANCE_NEGATIVE = "CORRECTION_MAKES_BALANCE_NEGATIVE";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);

    private WalletException(HttpStatus status, String code, String message) {
        super(status, code, message);
    }

    private WalletException(HttpStatus status, String code, String message, List<ApiError.FieldError> fieldErrors) {
        super(status, code, message, fieldErrors);
    }

    /**
     * 409: the worker already has an open withdrawal (requested or being processed). {@code openReferenceNumber} is
     * its reference, e.g. {@code WDR0000012}; {@code null} when it isn't known (the database refused a second one).
     */
    public static WalletException withdrawalAlreadyOpen(String openReferenceNumber) {
        String which = isBlank(openReferenceNumber) ? "an open withdrawal" : "an open withdrawal, " + openReferenceNumber;
        return new WalletException(HttpStatus.CONFLICT, WITHDRAWAL_ALREADY_OPEN, "This worker already has " + which
                + ". A new one can be requested once that one is paid or closed.");
    }

    /** 422: the amount is below the Minimum withdrawal setting, {@code minimumAmount}. */
    public static WalletException belowMinimum(BigDecimal minimumAmount) {
        String minimum = rupees(minimumAmount);
        return new WalletException(HttpStatus.UNPROCESSABLE_CONTENT, BELOW_MINIMUM_WITHDRAWAL,
                "The minimum withdrawal is " + minimum + ". Enter " + minimum + " or more.");
    }

    /**
     * 422: the amount is more than the worker's Available, {@code available}. Available can be zero or below zero
     * (payroll corrected pay already withdrawn); then nothing can be withdrawn.
     */
    public static WalletException insufficientBalance(BigDecimal available) {
        String message = available != null && available.signum() > 0
                ? "Only " + rupees(available) + " is available to withdraw. Enter " + rupees(available) + " or less."
                : "Nothing is available to withdraw: the available balance is " + rupees(available) + ".";
        return new WalletException(HttpStatus.UNPROCESSABLE_CONTENT, INSUFFICIENT_BALANCE, message);
    }

    /**
     * 422: the worker's bank account can't be paid. {@code whatIsMissing} says why in plain words, e.g. {@code no bank
     * account is saved for this worker} or {@code the bank account is not verified yet}.
     */
    public static WalletException bankNotVerified(String whatIsMissing) {
        String what = isBlank(whatIsMissing) ? "the bank account is not verified" : withoutFinalPeriod(whatIsMissing);
        return new WalletException(HttpStatus.UNPROCESSABLE_CONTENT, BANK_NOT_VERIFIED, "This worker can't be paid yet: "
                + what + ". Save and verify the worker's bank account first.");
    }

    /** 422: after the charge, {@code charge}, nothing would be left to send to the bank. */
    public static WalletException amountNotEnoughForCharge(BigDecimal charge) {
        String amount = rupees(charge);
        return new WalletException(HttpStatus.UNPROCESSABLE_CONTENT, AMOUNT_NOT_ENOUGH_FOR_CHARGE,
                "After the " + amount + " charge nothing is left to send. Withdraw more than " + amount + ".");
    }

    /**
     * 422: the two-person rule. The admin who requested the withdrawal can't also do {@code action}, given in plain
     * words, e.g. {@code mark this withdrawal paid}.
     */
    public static WalletException sameAdminNotAllowed(String action) {
        String what = isBlank(action) ? "do this step" : withoutFinalPeriod(action);
        return new WalletException(HttpStatus.UNPROCESSABLE_CONTENT, SAME_ADMIN_NOT_ALLOWED,
                "The admin who requested this withdrawal can't also " + what + ". Another admin must do it.");
    }

    /**
     * 409: the UTR is already recorded on the withdrawal {@code existingReferenceNumber} ({@code null} when it isn't
     * known). Also returned as a field error on {@code utr}, so the dialog can show it next to the field.
     */
    public static WalletException duplicateUtr(String utr, String existingReferenceNumber) {
        String message = isBlank(existingReferenceNumber)
                ? "This UTR is already recorded on another withdrawal."
                : "This UTR is already recorded on withdrawal " + existingReferenceNumber + ".";
        return new WalletException(HttpStatus.CONFLICT, DUPLICATE_UTR, message,
                List.of(new ApiError.FieldError("utr", message)));
    }

    /**
     * 422 (slice 3): an admin's correction would take back {@code -change} of pay already released, so the worker's
     * Available would go from {@code availableNow} to {@code availableAfter}, below zero. The same sentence as the
     * preview's {@link #correctionBlockedMessage}.
     */
    public static WalletException correctionMakesBalanceNegative(BigDecimal availableNow, BigDecimal change,
                                                                 BigDecimal availableAfter) {
        return new WalletException(HttpStatus.UNPROCESSABLE_CONTENT, CORRECTION_MAKES_BALANCE_NEGATIVE,
                correctionBlockedMessage(availableNow, change, availableAfter));
    }

    /** The words of {@link #correctionMakesBalanceNegative}, also shown on the correction preview. */
    static String correctionBlockedMessage(BigDecimal availableNow, BigDecimal change, BigDecimal availableAfter) {
        return "This correction takes back " + rupees(change.negate()) + " of pay the worker already has, and their "
                + "available balance is " + rupees(availableNow) + ", so it would go to " + rupees(availableAfter)
                + ". It can't be approved until the worker's available balance covers it (for example after more pay "
                + "is released, or an open withdrawal is cancelled or rejected).";
    }

    /** The preview's words for a correction that lowers the balance but leaves it at zero or more. */
    static String correctionAllowedMessage(BigDecimal availableNow, BigDecimal change, BigDecimal availableAfter) {
        return "This correction takes back " + rupees(change.negate()) + " of pay the worker already has. Their "
                + "available balance goes from " + rupees(availableNow) + " to " + rupees(availableAfter) + ".";
    }

    /**
     * 500: the wallet setting {@code settingLabel} (e.g. {@code Minimum withdrawal}) has no value in force on
     * {@code date}. Log it where it is thrown: the error handler doesn't.
     */
    public static WalletException settingNotConfigured(String settingLabel, LocalDate date) {
        return new WalletException(HttpStatus.INTERNAL_SERVER_ERROR, WALLET_SETTING_NOT_CONFIGURED,
                "No value for the wallet setting " + settingLabel + " on "
                        + (date == null ? "—" : DATE.format(date)) + ".");
    }

    private static String rupees(BigDecimal amount) {
        return WalletSettingKey.Unit.RUPEES.format(amount);
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private static String withoutFinalPeriod(String text) {
        String trimmed = text.strip();
        return trimmed.endsWith(".") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
