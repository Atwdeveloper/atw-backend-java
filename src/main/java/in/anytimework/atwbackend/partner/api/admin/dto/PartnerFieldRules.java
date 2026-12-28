package in.anytimework.atwbackend.partner.api.admin.dto;

import java.util.Locale;

/**
 * Format rules and normalization shared by several partner request DTOs, so "what a valid PAN looks like" is
 * written once. Annotation attributes must be compile-time constants, hence the {@code String} constants.
 */
public final class PartnerFieldRules {

    /** 10 digits starting 6-9: the Indian mobile numbering plan, without +91. */
    public static final String MOBILE_REGEX = "^[6-9][0-9]{9}$";
    public static final String MOBILE_MESSAGE = "must be a 10-digit Indian mobile number starting with 6-9 (no +91)";

    /** Aadhaar is always 12 digits (spaces are removed before this check). */
    public static final String AADHAAR_REGEX = "^[0-9]{12}$";
    public static final String AADHAAR_MESSAGE = "must be a 12-digit Aadhaar number";

    /** Officially published PAN structure; the 4th letter P means "individual" - partners are individuals only. */
    public static final String PAN_REGEX = "^[A-Z]{3}P[A-Z][0-9]{4}[A-Z]$";
    public static final String PAN_MESSAGE = "must be an individual's PAN: 5 letters (the 4th is P), 4 digits, 1 letter, e.g. ABCPE1234F";

    /** RBI IFSC structure: 4 letters (bank), a 0, then 6 letters/digits (branch). */
    public static final String IFSC_REGEX = "^[A-Z]{4}0[A-Z0-9]{6}$";
    public static final String IFSC_MESSAGE = "must be an 11-character IFSC code, e.g. SBIN0001234";

    /** Indian bank account numbers are 9-18 digits. */
    public static final String ACCOUNT_NUMBER_REGEX = "^[0-9]{9,18}$";
    public static final String ACCOUNT_NUMBER_MESSAGE = "must be 9 to 18 digits";

    /** 6 digits: the SMS codes this module sends. */
    public static final String SMS_CODE_REGEX = "^[0-9]{6}$";
    public static final String SMS_CODE_MESSAGE = "must be the 6-digit code from the SMS";

    private PartnerFieldRules() {
    }

    static String normalizeMobile(String value) {
        return value == null ? null : value.strip();
    }

    /**
     * Lowercase, and blank becomes null. The null matters: email is optional, and {@code @Email} accepts an
     * empty string - without this, "" would be saved as an email and two partners sending "" would collide on
     * the unique index (NULLs never do).
     */
    static String normalizeEmail(String value) {
        return value == null || value.isBlank() ? null : value.strip().toLowerCase(Locale.ROOT);
    }

    /** Trims an optional free-text value; blank becomes null. */
    static String normalizeOptionalText(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** Removes every whitespace character ("1234 5678 9012" becomes "123456789012"). */
    static String normalizeAadhaar(String value) {
        return value == null ? null : value.replaceAll("\\s", "");
    }

    static String normalizeUpper(String value) {
        return value == null ? null : value.strip().toUpperCase(Locale.ROOT);
    }

    static String normalizeDigits(String value) {
        return value == null ? null : value.replaceAll("\\s", "");
    }
}
