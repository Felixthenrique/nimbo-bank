package com.nimbo.auth;

import com.nimbo.auth.LoginException.Code;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Registration rules for email, name, and password. The frontend mirrors these rules for immediate
 * feedback, but the server remains authoritative.
 */
public final class Credentials {

    public static final String EMAIL_DOMAIN = "@nimbo.com";
    public static final int MIN_PASSWORD_LENGTH = 8;
    public static final int MAX_PASSWORD_LENGTH = 16;
    // BCrypt uses only the first 72 bytes; reject longer passwords rather than silently truncating
    // them.
    public static final int MAX_PASSWORD_BYTES = 72;
    public static final int MIN_NAME_LENGTH = 2;
    public static final int MAX_NAME_LENGTH = 60;
    // Local part: lowercase letters, digits, periods, hyphens, and underscores; starts and ends
    // with a letter or digit.
    static final int MAX_LOCAL_PART = 40;
    private static final Pattern EMAIL =
            Pattern.compile(
                    "^[a-z0-9](?:[a-z0-9._-]{0,"
                            + (MAX_LOCAL_PART - 2)
                            + "}[a-z0-9])?@nimbo\\.(?:com|test)$");
    // Letters from any language (including accents), spaces, apostrophes, hyphens, and periods.
    private static final Pattern NAME = Pattern.compile("^[\\p{L}\\p{M}][\\p{L}\\p{M} '.-]*$");

    private Credentials() {}

    /**
     * Trim leading and trailing whitespace and lowercase the address. Also used at login to locate
     * the same account.
     */
    public static String normalizeEmail(String raw) {
        return raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
    }

    public static String requireValidEmail(String raw) {
        String email = normalizeEmail(raw);
        if (!EMAIL.matcher(email).matches() || email.contains("..") || email.startsWith("guest.")) {
            throw new LoginException(
                    Code.INVALID_EMAIL,
                    "Use an internal e-mail ending in "
                            + EMAIL_DOMAIN
                            + " (letters, digits, dot, hyphen or underscore; at most "
                            + MAX_LOCAL_PART
                            + " characters before the @).");
        }
        return email;
    }

    /** Fictitious holder name with consecutive internal spaces collapsed. */
    public static String requireValidName(String raw) {
        String name = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        int length = name.codePointCount(0, name.length());
        if (length < MIN_NAME_LENGTH || length > MAX_NAME_LENGTH || !NAME.matcher(name).matches()) {
            throw new LoginException(
                    Code.INVALID_NAME,
                    "Name must have "
                            + MIN_NAME_LENGTH
                            + " to "
                            + MAX_NAME_LENGTH
                            + " characters: letters, spaces, apostrophe, hyphen or dot.");
        }
        return name;
    }

    /** Sign-in password, distinct from the six-digit transaction PIN. */
    public static void requireValidPassword(String password, String confirmation, String email) {
        if (password == null || !fitsBounds(password)) {
            throw new LoginException(
                    Code.INVALID_PASSWORD,
                    "Password must have "
                            + MIN_PASSWORD_LENGTH
                            + " to "
                            + MAX_PASSWORD_LENGTH
                            + " characters (at most "
                            + MAX_PASSWORD_BYTES
                            + " bytes), without line breaks.");
        }
        if (password.isBlank() || password.chars().allMatch(Character::isDigit)) {
            throw new LoginException(
                    Code.INVALID_PASSWORD,
                    "Password cannot be only digits or spaces; it is not the 6-digit movement"
                        + " PIN.");
        }
        if (password.strip().equalsIgnoreCase(email)) {
            throw new LoginException(Code.INVALID_PASSWORD, "Password cannot be the e-mail.");
        }
        if (!password.equals(confirmation)) {
            throw new LoginException(
                    Code.PASSWORD_CONFIRMATION_MISMATCH, "Password confirmation does not match.");
        }
    }

    /** New passwords must be 8 to 16 characters; legacy passwords may be longer. */
    static boolean fitsBounds(String password) {
        return fitsLoginBounds(password)
                && password.codePointCount(0, password.length()) <= MAX_PASSWORD_LENGTH;
    }

    /** Preserves access for accounts created under the previous 64-character maximum. */
    static boolean fitsLoginBounds(String password) {
        int length = password.codePointCount(0, password.length());
        return length >= MIN_PASSWORD_LENGTH
                && length <= 64
                && password.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES
                && password.codePoints().noneMatch(Character::isISOControl);
    }
}
