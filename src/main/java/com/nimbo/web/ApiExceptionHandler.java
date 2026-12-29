package com.nimbo.web;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import com.nimbo.account.AccountNotFoundException;
import com.nimbo.account.InvalidAmountException;
import com.nimbo.account.MovementIdempotency;
import com.nimbo.account.OperationRejectedException;
import com.nimbo.auth.LoginException;
import com.nimbo.pix.PixException;
import com.nimbo.security.AuthException;

/**
 * Padroniza as respostas de erro da API no formato application/problem+json.
 *
 * <p>400: requisição inválida. 404: conta ou chave Pix não encontrada. 409: chave Pix já cadastrada
 * ou alterada depois da consulta do destinatário.
 * 422: operação recusada por uma regra de negócio.
 * A classe também padroniza os erros gerados pelo Spring.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(com.nimbo.credit.CreditException.class)
    ProblemDetail credit(com.nimbo.credit.CreditException e) {
        return problem(e.status(), e.code(), e.getMessage());
    }

    @ExceptionHandler(MovementIdempotency.Failure.class)
    ProblemDetail idempotency(MovementIdempotency.Failure e) {
        return problem(e.status(), e.code(), e.getMessage());
    }

    @ExceptionHandler(AccountNotFoundException.class)
    ProblemDetail accountNotFound(AccountNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", e.getMessage());
    }

    @ExceptionHandler(InvalidAmountException.class)
    ProblemDetail invalidAmount(InvalidAmountException e) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_AMOUNT", e.getMessage());
    }

    @ExceptionHandler(OperationRejectedException.class)
    ProblemDetail rejected(OperationRejectedException e) {
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, e.getReason().name(), e.getMessage());
    }

    @ExceptionHandler(PixException.class)
    ProblemDetail pix(PixException e) {
        return problem(e.getCode().status(), e.getCode().name(), e.getMessage());
    }

    // Confirmação de movimentação: 401 sem token, 403 token/PIN/aparelho recusado, 429 bloqueio.
    @ExceptionHandler(AuthException.class)
    ResponseEntity<ProblemDetail> auth(AuthException e) {
        ProblemDetail body = problem(e.getCode().status(), e.getCode().name(), e.getMessage());
        e.getProperties().forEach(body::setProperty);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(e.getCode().status());
        if (e.getProperties().get("retryAfterSeconds") instanceof Long seconds) {
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
        }
        return response.contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }

    // Cadastro e login: 400 dados inválidos, 401 credenciais, 409 e-mail indisponível, 429 limite.
    @ExceptionHandler(LoginException.class)
    ResponseEntity<ProblemDetail> login(LoginException e) {
        ProblemDetail body = problem(e.getCode().status(), e.getCode().name(), e.getMessage());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(e.getCode().status());
        if (e.getRetryAfterSeconds() != null) {
            body.setProperty("retryAfterSeconds", e.getRetryAfterSeconds());
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(e.getRetryAfterSeconds()));
        }
        return response.contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }

    // Retorna uma mensagem clara para JSON inválido ou valores fora do formato esperado.
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail body = problem(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST",
                "Request body is missing or malformed. Amounts must be JSON integers of cents "
                        + "between 1 and " + Integer.MAX_VALUE + "; account ids and Pix keyIds must be UUIDs; "
                        + "Pix key types must be EMAIL, CPF, PHONE or RANDOM.");
        return handleExceptionInternal(ex, body, headers, HttpStatus.BAD_REQUEST, request);
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }
}
