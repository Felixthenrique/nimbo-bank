package com.nimbo.security;

import java.util.UUID;

import com.nimbo.account.InvalidAmountException;
import com.nimbo.pix.PixDescription;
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
        WITHDRAWAL, CARD_ISSUE, CARD_DETAILS, CARD_LOCK, CARD_UNLOCK, CARD_PURCHASE, CARD_PAYMENT, LOAN_CONTRACT, LOAN_REPAYMENT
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
        String cleanDescription = PixDescription.normalize(description);
        PixKeys.ParsedKey key = PixKeys.parse(rawKey, type);
        return new MovementIntent(source, Kind.PIX, amount, null, key.type(), key.value(), keyId, cleanDescription);
    }

    /** Constrói uma confirmação tipada; todos os parâmetros da operação ficam vinculados ao token. */
    public static MovementIntent credit(UUID source, Kind kind, Integer amount, UUID target, String reference,
                                        Integer installments) {
        if (kind == Kind.CARD_ISSUE || kind == Kind.CARD_DETAILS || kind == Kind.CARD_LOCK || kind == Kind.CARD_UNLOCK) {
            return new MovementIntent(source, kind, 0, null, null, null, null, null);
        }
        String normalized = reference == null ? null : reference.strip();
        switch (kind) {
            case CARD_PURCHASE -> {
                if (normalized == null || normalized.isBlank() || normalized.length() > 100
                        || normalized.codePoints().anyMatch(Character::isISOControl)
                        || installments == null || installments < 1 || installments > 12) {
                    throw new AuthException(AuthException.Code.INVALID_OPERATION, "Invalid merchant or installments.");
                }
                normalized = installments + ":" + normalized;
                target = null;
            }
            case CARD_PAYMENT -> {
                if (normalized == null || !normalized.matches("[0-9]{4}-[0-9]{2}")) {
                    throw new AuthException(AuthException.Code.INVALID_OPERATION, "Invoice month is required.");
                }
                target = null;
            }
            case LOAN_CONTRACT -> {
                if (target == null) throw new AuthException(AuthException.Code.INVALID_OPERATION, "Quote ID is required.");
                normalized = null;
            }
            case LOAN_REPAYMENT -> {
                if (target == null || installments == null || installments < 1 || installments > 24) {
                    throw new AuthException(AuthException.Code.INVALID_OPERATION, "Loan and installment are required.");
                }
                normalized = Integer.toString(installments);
            }
            default -> throw new AuthException(AuthException.Code.INVALID_OPERATION, "Invalid credit operation.");
        }
        return new MovementIntent(source, kind, positive(amount), target, null, null, null, normalized);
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
