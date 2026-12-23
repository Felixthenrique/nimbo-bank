package com.nimbo.security;

import java.util.UUID;

import com.nimbo.account.InvalidAmountException;
import com.nimbo.pix.PixController;
import com.nimbo.pix.PixException;
import com.nimbo.pix.PixKeyType;
import com.nimbo.pix.PixKeys;

/**
 * Conteúdo completo de uma saída de dinheiro. A autorização emitida fica presa a este valor:
 * qualquer diferença (conta, tipo, destino, keyId, valor ou descrição) invalida o token.
 *
 * <p>Os campos são normalizados aqui, pelas mesmas regras usadas na execução (chave Pix canônica,
 * descrição sem espaços nas pontas), para que a comparação seja um {@code equals} do record.
 */
public record MovementIntent(
        UUID sourceAccountId,
        Kind kind,
        int amountCents,
        UUID toAccountId,
        PixKeyType pixKeyType,
        String pixKey,
        UUID pixKeyId,
        String description) {

    public enum Kind {
        PIX,
        TRANSFER,
        WITHDRAWAL
    }

    public static MovementIntent withdrawal(UUID source, Integer amountCents) {
        return new MovementIntent(source, Kind.WITHDRAWAL, positive(amountCents), null, null, null, null, null);
    }

    public static MovementIntent transfer(UUID source, UUID toAccountId, Integer amountCents) {
        if (toAccountId == null) {
            throw new AuthException(AuthException.Code.INVALID_OPERATION, "toAccountId is required.");
        }
        return new MovementIntent(source, Kind.TRANSFER, positive(amountCents), toAccountId, null, null, null, null);
    }

    /** O destino do Pix é o registro consultado: tipo, chave canônica e keyId. */
    public static MovementIntent pix(UUID source, String rawKey, PixKeyType type, UUID keyId, Integer amountCents,
                                     String description) {
        int amount = positive(amountCents);
        if (keyId == null) {
            throw new PixException(PixException.Code.PIX_KEY_ID_REQUIRED,
                    "keyId is required. Look up the recipient first and send the keyId it returned.");
        }
        String cleanDescription = PixController.cleanDescription(description);
        PixKeys.ParsedKey key = PixKeys.parse(rawKey, type);
        return new MovementIntent(source, Kind.PIX, amount, null, key.type(), key.value(), keyId, cleanDescription);
    }

    private static int positive(Integer amountCents) {
        if (amountCents == null) {
            throw new InvalidAmountException("amountCents is required.");
        }
        if (amountCents <= 0) {
            throw new InvalidAmountException("amountCents must be a positive integer.");
        }
        return amountCents;
    }
}
