package ro.einvoice.validation;

import java.util.Optional;

/**
 * Romanian fiscal code (CUI / CIF) helpers. The last digit is a check digit computed with the
 * test key 753217532 (the algorithm ANAF publishes for legal entities).
 */
public final class RomanianCui {

    private static final int[] KEY = {7, 5, 3, 2, 1, 7, 5, 3, 2};

    private RomanianCui() {
    }

    /** Strips an optional {@code RO} prefix and spaces; returns the digits or empty if it is not 2-10 digits without a leading zero. */
    public static Optional<String> normalize(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String s = raw.strip().toUpperCase().replace(" ", "");
        if (s.startsWith("RO")) {
            s = s.substring(2);
        }
        return s.matches("[1-9]\\d{1,9}") ? Optional.of(s) : Optional.empty();
    }

    /** True when {@code raw} (with or without the RO prefix) has a valid check digit. */
    public static boolean isValid(String raw) {
        return normalize(raw).map(RomanianCui::checkDigitMatches).orElse(false);
    }

    /** Computes the check digit for the body (all digits but the last). */
    public static int checkDigit(String body) {
        String padded = "0".repeat(9 - body.length()) + body;
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += (padded.charAt(i) - '0') * KEY[i];
        }
        int c = sum * 10 % 11;
        return c == 10 ? 0 : c;
    }

    private static boolean checkDigitMatches(String digits) {
        String body = digits.substring(0, digits.length() - 1);
        return checkDigit(body) == digits.charAt(digits.length() - 1) - '0';
    }
}
