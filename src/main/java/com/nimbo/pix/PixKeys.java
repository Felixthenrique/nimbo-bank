package com.nimbo.pix;

import com.nimbo.pix.PixException.Code;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Identifies the Pix key type and converts the value to the canonical registration form.
 *
 * <p>Validation checks format only; the simulator does not verify ownership or consult external
 * services. Canonical forms: lowercase email, 11-digit CPF, mobile phone as {@code
 * +55DDD9XXXXXXXX}, and random keys as lowercase UUIDs. Matches the frontend rules in {@code
 * pix.ts}.
 */
public final class PixKeys {

    // Email length limit used by Pix.
    static final int MAX_EMAIL_LENGTH = 77;

    // Accept only domains reserved for testing (RFC 2606 and RFC 6761) to avoid real personal data.
    private static final List<String> TEST_DOMAIN_SUFFIXES =
            List.of(".test", ".example", ".invalid", ".localhost");
    private static final List<String> TEST_DOMAINS =
            List.of("example.com", "example.net", "example.org");

    private static final Pattern EMAIL =
            Pattern.compile(
                    "^[a-z0-9._%+-]+@[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+$");
    private static final Pattern UUID_FORMAT =
            Pattern.compile(
                    "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern CPF_FORMATTED =
            Pattern.compile("^\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}$");
    private static final Pattern CPF_DIGITS = Pattern.compile("^\\d{11}$");
    private static final Pattern NUMERIC = Pattern.compile("^[\\d\\s().+-]+$");
    // Two-digit area code from digits 1–9, followed by a nine-digit mobile number starting with 9.
    private static final Pattern MOBILE = Pattern.compile("^[1-9]{2}9\\d{8}$");

    private PixKeys() {}

    /** Validated key in canonical form. */
    public record ParsedKey(PixKeyType type, String value) {}

    /**
     * Possible types for the input text. Returns empty when none match, and two types when 11
     * unformatted digits may represent either a CPF or a mobile number.
     */
    public static List<PixKeyType> detect(String raw) {
        String text = raw == null ? "" : raw.strip();
        if (text.isEmpty()) {
            return List.of();
        }
        if (text.contains("@")) {
            return List.of(PixKeyType.EMAIL);
        }
        if (UUID_FORMAT.matcher(text).matches()) {
            return List.of(PixKeyType.RANDOM);
        }
        if (CPF_FORMATTED.matcher(text).matches()) {
            return List.of(PixKeyType.CPF);
        }
        if (!NUMERIC.matcher(text).matches()) {
            return List.of();
        }
        String digits = digitsOf(text);
        if (text.startsWith("+") || text.contains("(") || digits.length() == 13) {
            return List.of(PixKeyType.PHONE);
        }
        if (digits.length() == 11) {
            boolean cpf = isValidCpf(digits);
            boolean phone = MOBILE.matcher(digits).matches();
            if (cpf && phone) {
                return List.of(PixKeyType.CPF, PixKeyType.PHONE);
            }
            if (cpf) {
                return List.of(PixKeyType.CPF);
            }
            if (phone) {
                return List.of(PixKeyType.PHONE);
            }
        }
        return List.of();
    }

    /**
     * Validates and normalizes a key. If no type is supplied, detects it and rejects ambiguous
     * inputs.
     */
    public static ParsedKey parse(String raw, PixKeyType type) {
        if (raw == null || raw.isBlank()) {
            throw new PixException(Code.INVALID_PIX_KEY, "Pix key is required.");
        }
        if (type == null) {
            List<PixKeyType> candidates = detect(raw);
            if (candidates.isEmpty()) {
                throw new PixException(
                        Code.INVALID_PIX_KEY,
                        "Unrecognized Pix key. Use an e-mail, CPF, mobile phone or random key.");
            }
            if (candidates.size() > 1) {
                throw new PixException(
                        Code.AMBIGUOUS_PIX_KEY,
                        "These 11 digits are a valid CPF and a valid mobile phone. Inform the key"
                            + " type.");
            }
            type = candidates.getFirst();
        }
        return new ParsedKey(type, normalize(type, raw.strip()));
    }

    private static String normalize(PixKeyType type, String text) {
        return switch (type) {
            case EMAIL -> normalizeEmail(text);
            case CPF -> normalizeCpf(text);
            case PHONE -> normalizePhone(text);
            case RANDOM -> normalizeRandom(text);
        };
    }

    private static String normalizeEmail(String text) {
        String email = text.toLowerCase(Locale.ROOT);
        if (email.length() > MAX_EMAIL_LENGTH || !EMAIL.matcher(email).matches()) {
            throw invalid("Invalid e-mail key.");
        }
        String domain = email.substring(email.indexOf('@') + 1);
        boolean testDomain =
                TEST_DOMAINS.contains(domain)
                        || TEST_DOMAIN_SUFFIXES.stream().anyMatch(domain::endsWith);
        if (!testDomain) {
            throw invalid(
                    "Only test domains are accepted (for example name@nimbo.test). Do not use real"
                        + " e-mails.");
        }
        return email;
    }

    private static String normalizeCpf(String text) {
        if (!CPF_FORMATTED.matcher(text).matches() && !CPF_DIGITS.matcher(text).matches()) {
            throw invalid("CPF must have 11 digits, optionally formatted as 000.000.000-00.");
        }
        String digits = digitsOf(text);
        if (!isValidCpf(digits)) {
            throw invalid("Invalid CPF check digits.");
        }
        return digits;
    }

    private static String normalizePhone(String text) {
        if (!NUMERIC.matcher(text).matches()) {
            throw invalid("Invalid mobile phone key.");
        }
        String digits = digitsOf(text);
        String national;
        if (digits.length() == 13 && digits.startsWith("55")) {
            national = digits.substring(2);
        } else if (digits.length() == 11 && !text.startsWith("+")) {
            national = digits;
        } else {
            throw invalid(
                    "Mobile phone must be +55, area code and 9 digits, as +55 11 90000-0000.");
        }
        if (!MOBILE.matcher(national).matches()) {
            throw invalid("Mobile phone must have a valid area code and 9 digits starting with 9.");
        }
        return "+55" + national;
    }

    private static String normalizeRandom(String text) {
        if (!UUID_FORMAT.matcher(text).matches()) {
            throw invalid("Random keys are UUIDs generated by the server.");
        }
        return text.toLowerCase(Locale.ROOT);
    }

    static boolean isValidCpf(String digits) {
        if (!CPF_DIGITS.matcher(digits).matches() || digits.chars().distinct().count() == 1) {
            return false;
        }
        return checkDigit(digits, 9) == digits.charAt(9) - '0'
                && checkDigit(digits, 10) == digits.charAt(10) - '0';
    }

    // CPF check digit: weighted sum of the first n digits, modulo 11.
    private static int checkDigit(String digits, int length) {
        int sum = 0;
        for (int i = 0; i < length; i++) {
            sum += (digits.charAt(i) - '0') * (length + 1 - i);
        }
        int rest = (sum * 10) % 11;
        return rest == 10 ? 0 : rest;
    }

    private static String digitsOf(String text) {
        return text.replaceAll("\\D", "");
    }

    private static PixException invalid(String message) {
        return new PixException(Code.INVALID_PIX_KEY, message);
    }
}
