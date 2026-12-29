package com.nimbo.pix;

import com.nimbo.pix.PixException.Code;

/** Regra compartilhada pela autorização e pela execução do Pix, independente da API HTTP. */
public final class PixDescription {
    static final int MAX_DESCRIPTION_LENGTH = 140;

    private PixDescription() {
    }

    /** Descrição sem espaços nas pontas; vazia vira null. Também usada para montar a autorização. */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.strip();
        if (text.codePointCount(0, text.length()) > MAX_DESCRIPTION_LENGTH) {
            throw new PixException(Code.INVALID_DESCRIPTION,
                    "Description must have at most " + MAX_DESCRIPTION_LENGTH + " characters.");
        }
        if (text.codePoints().anyMatch(Character::isISOControl)) {
            throw new PixException(Code.INVALID_DESCRIPTION, "Description cannot contain line breaks or control characters.");
        }
        return text;
    }

}
