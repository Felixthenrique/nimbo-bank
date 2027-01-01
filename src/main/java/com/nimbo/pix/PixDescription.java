package com.nimbo.pix;

import com.nimbo.pix.PixException.Code;

/** Shared validation rule for Pix authorization and execution, independent of the HTTP API. */
public final class PixDescription {
    static final int MAX_DESCRIPTION_LENGTH = 140;

    private PixDescription() {}

    /**
     * Trims the description and converts blank values to null. Also used when constructing
     * authorization intents.
     */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.strip();
        if (text.codePointCount(0, text.length()) > MAX_DESCRIPTION_LENGTH) {
            throw new PixException(
                    Code.INVALID_DESCRIPTION,
                    "Description must have at most " + MAX_DESCRIPTION_LENGTH + " characters.");
        }
        if (text.codePoints().anyMatch(Character::isISOControl)) {
            throw new PixException(
                    Code.INVALID_DESCRIPTION,
                    "Description cannot contain line breaks or control characters.");
        }
        return text;
    }
}
