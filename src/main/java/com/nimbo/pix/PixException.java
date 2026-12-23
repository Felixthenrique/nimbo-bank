package com.nimbo.pix;

import org.springframework.http.HttpStatus;

/** Erro do Pix simulado. O código é estável para o frontend; a mensagem serve para depuração. */
public class PixException extends RuntimeException {

    public enum Code {
        INVALID_PIX_KEY(HttpStatus.BAD_REQUEST),
        AMBIGUOUS_PIX_KEY(HttpStatus.BAD_REQUEST),
        INVALID_DESCRIPTION(HttpStatus.BAD_REQUEST),
        // A transferência chegou sem o keyId devolvido pela consulta.
        PIX_KEY_ID_REQUIRED(HttpStatus.BAD_REQUEST),
        PIX_KEY_NOT_FOUND(HttpStatus.NOT_FOUND),
        PIX_KEY_ALREADY_REGISTERED(HttpStatus.CONFLICT),
        // A chave foi removida ou recadastrada entre a consulta e a confirmação.
        PIX_KEY_CHANGED(HttpStatus.CONFLICT),
        PIX_KEY_LIMIT_REACHED(HttpStatus.UNPROCESSABLE_ENTITY);

        private final HttpStatus status;

        Code(HttpStatus status) {
            this.status = status;
        }

        public HttpStatus status() {
            return status;
        }
    }

    private final Code code;

    public PixException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
