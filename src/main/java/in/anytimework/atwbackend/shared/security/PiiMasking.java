package in.anytimework.atwbackend.shared.security;

/** Masks a sensitive identifier for display to a caller without the permission to see it unmasked. */
public final class PiiMasking {

    private static final int VISIBLE_SUFFIX_LENGTH = 4;

    private PiiMasking() {
    }

    /** Replaces every character but the last 4 with '*' (fewer than 4 total: masks all of it). Null/blank passes through. */
    public static String maskTail(String value) {
        if (value == null || value.isBlank()) {
            return value;
        }
        if (value.length() <= VISIBLE_SUFFIX_LENGTH) {
            return "*".repeat(value.length());
        }
        return "*".repeat(value.length() - VISIBLE_SUFFIX_LENGTH) + value.substring(value.length() - VISIBLE_SUFFIX_LENGTH);
    }

    /**
     * Keeps the first {@code prefixVisible} and last {@code suffixVisible} characters, masking
     * everything between - e.g. an IFSC code "SBIN0001234" with (2, 2) becomes "SB*******34". Suited to
     * structured identifiers where a fixed prefix/suffix carries little sensitivity on its own (an
     * IFSC's bank code) but the middle does. If the value is too short to show both ends without
     * overlap, masks all of it. Null/blank passes through.
     */
    public static String maskMiddle(String value, int prefixVisible, int suffixVisible) {
        if (value == null || value.isBlank()) {
            return value;
        }
        if (value.length() <= prefixVisible + suffixVisible) {
            return "*".repeat(value.length());
        }
        String prefix = value.substring(0, prefixVisible);
        String suffix = value.substring(value.length() - suffixVisible);
        int maskedLength = value.length() - prefixVisible - suffixVisible;
        return prefix + "*".repeat(maskedLength) + suffix;
    }
}
