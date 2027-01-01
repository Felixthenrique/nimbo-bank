package com.nimbo.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.nimbo.account.AccountService;
import com.nimbo.pix.PixKeyType;
import com.nimbo.security.MovementIntent.Kind;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Test-account security: transaction PIN, WebAuthn devices, and movement authorization issuance.
 *
 * <p>PINs travel only in JSON bodies, never in URLs or responses. Receiving records use {@code
 * char[]} arrays that are wiped after verification, and their toString implementations never print
 * PINs.
 */
@RestController
public class SecurityController {

    private final AccountService accounts;
    private final PinService pins;
    private final MovementAuthorizations authorizations;
    private final WebAuthnService webauthn;
    private final RecentPurchaseAccess recentPurchases;

    public SecurityController(
            AccountService accounts,
            PinService pins,
            MovementAuthorizations authorizations,
            WebAuthnService webauthn,
            RecentPurchaseAccess recentPurchases) {
        this.accounts = accounts;
        this.pins = pins;
        this.authorizations = authorizations;
        this.webauthn = webauthn;
        this.recentPurchases = recentPurchases;
    }

    @GetMapping("/accounts/{accountId}/security")
    public SecurityStatus status(@PathVariable("accountId") UUID accountId) {
        accounts.requireExisting(accountId);
        PinService.PinStatus pin = pins.status(accountId);
        return new SecurityStatus(
                pin.configured(),
                pin.locked(),
                pin.retryAfterSeconds(),
                pin.remainingAttempts(),
                new DeviceStatus(
                        webauthn.enabled(), webauthn.rpId(), webauthn.devicesOf(accountId)));
    }

    @PostMapping("/accounts/{accountId}/security/pin")
    @ResponseStatus(HttpStatus.CREATED)
    public SecurityStatus createPin(
            @PathVariable("accountId") UUID accountId, @RequestBody CreatePinRequest request) {
        accounts.requireExisting(accountId);
        pins.register(accountId, request.pin(), request.pinConfirmation());
        return status(accountId);
    }

    @PutMapping("/accounts/{accountId}/security/pin")
    public SecurityStatus changePin(
            @PathVariable("accountId") UUID accountId, @RequestBody ChangePinRequest request) {
        accounts.requireExisting(accountId);
        pins.change(
                accountId, request.currentPin(), request.newPin(), request.newPinConfirmation());
        return status(accountId);
    }

    @PostMapping("/accounts/{accountId}/security/pin/verification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyPin(
            @PathVariable("accountId") UUID accountId, @RequestBody PinRequest request) {
        accounts.requireExisting(accountId);
        pins.verify(accountId, request.pin());
    }

    /** Verifies the PIN and returns a token valid only for the specified movement. */
    @PostMapping("/accounts/{accountId}/security/authorizations")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthorizationResponse authorizeWithPin(
            @PathVariable("accountId") UUID accountId,
            @RequestBody PinAuthorizationRequest request) {
        accounts.requireExisting(accountId);
        MovementIntent intent = toIntent(accountId, request.operation());
        if (intent.kind() == Kind.CARD_PURCHASE && intent.toAccountId() != null) {
            recentPurchases.grant(accountId, pins.verifyForPurchase(accountId, request.pin()));
        } else {
            pins.verify(accountId, request.pin());
        }
        return AuthorizationResponse.of(authorizations.issue(intent), "PIN");
    }

    /** A separate, intent-bound one-use token after a recent PIN-confirmed catalog purchase. */
    @PostMapping("/accounts/{accountId}/security/purchase-authorizations")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthorizationResponse authorizeRecentPurchase(
            @PathVariable("accountId") UUID accountId, @RequestBody OperationEnvelope request) {
        accounts.requireExisting(accountId);
        MovementIntent intent = toIntent(accountId, request.operation());
        return AuthorizationResponse.of(
                authorizations.issueRecentPurchase(intent), "RECENT_PURCHASE");
    }

    @PostMapping("/accounts/{accountId}/security/webauthn/registration-options")
    public WebAuthnService.Options registrationOptions(
            @PathVariable("accountId") UUID accountId, @RequestBody PinRequest request) {
        accounts.requireExisting(accountId);
        return webauthn.startRegistration(accountId, request.pin());
    }

    @PostMapping("/accounts/{accountId}/security/webauthn/registrations")
    @ResponseStatus(HttpStatus.CREATED)
    public WebAuthnService.DeviceCredential register(
            @PathVariable("accountId") UUID accountId, @RequestBody CredentialRequest request) {
        accounts.requireExisting(accountId);
        return webauthn.finishRegistration(accountId, request.requestId(), request.credential());
    }

    @PostMapping("/accounts/{accountId}/security/webauthn/authentication-options")
    public WebAuthnService.Options authenticationOptions(
            @PathVariable("accountId") UUID accountId, @RequestBody OperationEnvelope request) {
        accounts.requireExisting(accountId);
        return webauthn.startAssertion(accountId, toIntent(accountId, request.operation()));
    }

    @PostMapping("/accounts/{accountId}/security/webauthn/authorizations")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthorizationResponse authorizeWithDevice(
            @PathVariable("accountId") UUID accountId, @RequestBody CredentialRequest request) {
        accounts.requireExisting(accountId);
        return AuthorizationResponse.of(
                webauthn.finishAssertion(accountId, request.requestId(), request.credential()),
                "WEBAUTHN");
    }

    @PostMapping("/accounts/{accountId}/security/webauthn/credentials/removal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeDevice(
            @PathVariable("accountId") UUID accountId, @RequestBody RemoveDeviceRequest request) {
        accounts.requireExisting(accountId);
        webauthn.remove(accountId, request.credentialId(), request.pin());
    }

    private static MovementIntent toIntent(UUID accountId, Operation operation) {
        if (operation == null || operation.type() == null) {
            throw new AuthException(
                    AuthException.Code.INVALID_OPERATION,
                    "operation.type is required: PIX, TRANSFER or WITHDRAWAL.");
        }
        return switch (operation.type()) {
            case PIX ->
                    MovementIntent.pix(
                            accountId,
                            operation.key(),
                            operation.keyType(),
                            operation.keyId(),
                            operation.amountCents(),
                            operation.description());
            case TRANSFER ->
                    MovementIntent.transfer(
                            accountId, operation.toAccountId(), operation.amountCents());
            case WITHDRAWAL -> MovementIntent.withdrawal(accountId, operation.amountCents());
            case RESERVE_SAVE, RESERVE_REDEEM ->
                    MovementIntent.reserve(accountId, operation.type(), operation.amountCents());
            case CARD_ISSUE,
                            CARD_DETAILS,
                            CARD_LOCK,
                            CARD_UNLOCK,
                            CARD_PURCHASE,
                            CARD_PAYMENT,
                            CARD_ANTICIPATION,
                            LOAN_CONTRACT,
                            LOAN_REPAYMENT ->
                    MovementIntent.credit(
                            accountId,
                            operation.type(),
                            operation.amountCents(),
                            operation.toAccountId(),
                            operation.description(),
                            operation.installments());
        };
    }

    public record SecurityStatus(
            boolean pinConfigured,
            boolean pinLocked,
            Long retryAfterSeconds,
            int remainingAttempts,
            DeviceStatus device) {}

    public record DeviceStatus(
            boolean enabled, String rpId, List<WebAuthnService.DeviceCredential> credentials) {}

    /** Operation to authorize. Only fields relevant to the specified type are used. */
    public record Operation(
            Kind type,
            Integer amountCents,
            UUID toAccountId,
            String key,
            PixKeyType keyType,
            UUID keyId,
            String description,
            Integer installments) {
        public Operation(
                Kind type,
                Integer amountCents,
                UUID toAccountId,
                String key,
                PixKeyType keyType,
                UUID keyId,
                String description) {
            this(type, amountCents, toAccountId, key, keyType, keyId, description, null);
        }
    }

    public record OperationEnvelope(Operation operation) {}

    public record AuthorizationResponse(String token, Instant expiresAt, String method) {
        static AuthorizationResponse of(MovementAuthorizations.Issued issued, String method) {
            return new AuthorizationResponse(issued.token(), issued.expiresAt(), method);
        }

        @Override
        public String toString() {
            return "AuthorizationResponse[token=***, expiresAt="
                    + expiresAt
                    + ", method="
                    + method
                    + "]";
        }
    }

    public record PinRequest(char[] pin) {
        @Override
        public String toString() {
            return "PinRequest[pin=***]";
        }
    }

    public record CreatePinRequest(char[] pin, char[] pinConfirmation) {
        @Override
        public String toString() {
            return "CreatePinRequest[***]";
        }
    }

    public record ChangePinRequest(char[] currentPin, char[] newPin, char[] newPinConfirmation) {
        @Override
        public String toString() {
            return "ChangePinRequest[***]";
        }
    }

    public record PinAuthorizationRequest(char[] pin, Operation operation) {
        @Override
        public String toString() {
            return "PinAuthorizationRequest[pin=***, operation=" + operation + "]";
        }
    }

    public record RemoveDeviceRequest(String credentialId, char[] pin) {
        @Override
        public String toString() {
            return "RemoveDeviceRequest[credentialId=" + credentialId + ", pin=***]";
        }
    }

    public record CredentialRequest(String requestId, JsonNode credential) {}
}
