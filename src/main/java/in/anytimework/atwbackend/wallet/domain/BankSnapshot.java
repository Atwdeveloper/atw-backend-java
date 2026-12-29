package in.anytimework.atwbackend.wallet.domain;

import in.anytimework.atwbackend.shared.security.PiiMasking;

/**
 * The worker's payout bank account, copied onto a withdrawal when it is requested (build spec D5). Finance pays the
 * account the worker had then, even if the worker's bank details change later. The withdrawal row keeps the account
 * number encrypted and {@link #accountLast4()} in clear text for the lists.
 *
 * <p>{@link #toString()} masks every field, so a snapshot never puts an account number in a log.</p>
 *
 * @param accountHolderName stripped, 1 to {@value #HOLDER_NAME_MAX_LENGTH} characters
 * @param bankName          stripped, at most {@value #BANK_NAME_MAX_LENGTH} characters; {@code null} when none is on
 *                          file
 * @param accountNumber     the full account number, stripped, not blank
 * @param ifscCode          stripped, 1 to {@value #IFSC_MAX_LENGTH} characters
 */
public record BankSnapshot(String accountHolderName, String bankName, String accountNumber, String ifscCode) {

    /** The longest holder name ({@code wallet_withdrawal.bank_holder_name}, VARCHAR(150)). */
    public static final int HOLDER_NAME_MAX_LENGTH = 150;

    /** The longest bank name ({@code wallet_withdrawal.bank_name}, VARCHAR(150)). */
    public static final int BANK_NAME_MAX_LENGTH = 150;

    /** The longest IFSC code ({@code wallet_withdrawal.bank_ifsc}, VARCHAR(15)). */
    public static final int IFSC_MAX_LENGTH = 15;

    private static final int LAST_DIGITS = 4;

    public BankSnapshot {
        accountHolderName = required(accountHolderName, "accountHolderName", HOLDER_NAME_MAX_LENGTH);
        accountNumber = required(accountNumber, "accountNumber", Integer.MAX_VALUE);
        ifscCode = required(ifscCode, "ifscCode", IFSC_MAX_LENGTH);
        bankName = bankName == null || bankName.isBlank() ? null : bankName.strip();
        if (bankName != null && bankName.length() > BANK_NAME_MAX_LENGTH) {
            throw new IllegalArgumentException("A bank name is at most " + BANK_NAME_MAX_LENGTH + " characters");
        }
    }

    /** The account number's last 4 characters, spaces left out (all of it when it is shorter). */
    public String accountLast4() {
        return lastFourOf(accountNumber);
    }

    /**
     * The last 4 characters of an account number, spaces left out (all of it when it is shorter): what lists and the
     * summary show instead of the number.
     *
     * @return {@code null} when the number is {@code null} or blank
     */
    public static String lastFourOf(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            return null;
        }
        String compact = accountNumber.replaceAll("\\s+", "");
        return compact.length() <= LAST_DIGITS ? compact : compact.substring(compact.length() - LAST_DIGITS);
    }

    /** Every field masked, so this never puts an account number or a name in a log. */
    @Override
    public String toString() {
        return "BankSnapshot[accountHolderName=" + PiiMasking.maskTail(accountHolderName)
                + ", bankName=" + PiiMasking.maskTail(bankName)
                + ", accountNumber=" + PiiMasking.maskTail(accountNumber)
                + ", ifscCode=" + PiiMasking.maskMiddle(ifscCode, 2, 2) + "]";
    }

    private static String required(String value, String name, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        String stripped = value.strip();
        if (stripped.length() > maxLength) {
            throw new IllegalArgumentException(name + " is at most " + maxLength + " characters");
        }
        return stripped;
    }
}
