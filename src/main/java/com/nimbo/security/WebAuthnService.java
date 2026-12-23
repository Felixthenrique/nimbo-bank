package com.nimbo.security;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.security.AuthException.Code;
import com.yubico.webauthn.AssertionRequest;
import com.yubico.webauthn.AssertionResult;
import com.yubico.webauthn.CredentialRepository;
import com.yubico.webauthn.FinishAssertionOptions;
import com.yubico.webauthn.FinishRegistrationOptions;
import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.RegistrationResult;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.StartAssertionOptions;
import com.yubico.webauthn.StartRegistrationOptions;
import com.yubico.webauthn.data.AttestationConveyancePreference;
import com.yubico.webauthn.data.AuthenticatorAttachment;
import com.yubico.webauthn.data.AuthenticatorSelectionCriteria;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredential;
import com.yubico.webauthn.data.PublicKeyCredentialCreationOptions;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import com.yubico.webauthn.data.PublicKeyCredentialParameters;
import com.yubico.webauthn.data.RelyingPartyIdentity;
import com.yubico.webauthn.data.ResidentKeyRequirement;
import com.yubico.webauthn.data.UserIdentity;
import com.yubico.webauthn.data.UserVerificationRequirement;
import com.yubico.webauthn.exception.AssertionFailedException;
import com.yubico.webauthn.exception.RegistrationFailedException;

/**
 * Biometria/bloqueio de tela do aparelho via WebAuthn, verificado no servidor pela biblioteca
 * oficial da Yubico (webauthn-server-core).
 *
 * <p>O servidor nunca recebe biometria: o autenticador do aparelho confere a pessoa localmente e
 * assina o desafio com uma chave privada que não sai dele. Aqui conferimos a assinatura com a
 * chave pública registrada, o desafio, a origem, o RP ID, a flag de verificação do usuário (UV)
 * e o contador de assinaturas. Só então emitimos a autorização, presa à movimentação guardada
 * no servidor quando o desafio foi criado — nada que o cliente diga depois muda o que foi autorizado.
 *
 * <p>Desafios pendentes são de uso único (removidos do mapa antes da verificação) e expiram.
 * Tudo fica em memória e some ao reiniciar.
 */
@Service
public class WebAuthnService {

    private final SecurityProperties.WebAuthn config;
    private final PinService pins;
    private final MovementAuthorizations authorizations;
    private final Clock clock;
    private final Duration challengeTtl;
    private final ObjectMapper json;
    private final SecureRandom random = new SecureRandom();
    private final MemoryCredentials credentials = new MemoryCredentials();
    private final RelyingParty relyingParty;
    private final Map<String, PendingRegistration> registrations = new ConcurrentHashMap<>();
    private final Map<String, PendingAssertion> assertions = new ConcurrentHashMap<>();
    private final Map<UUID, Object> accountLocks = new ConcurrentHashMap<>();

    public WebAuthnService(SecurityProperties properties, PinService pins, MovementAuthorizations authorizations,
                           Clock clock, ObjectMapper json) {
        this.config = properties.webauthn();
        this.pins = pins;
        this.authorizations = authorizations;
        this.clock = clock;
        this.challengeTtl = properties.challengeTtl();
        this.json = json;
        this.relyingParty = RelyingParty.builder()
                .identity(RelyingPartyIdentity.builder().id(config.rpId()).name(config.rpName()).build())
                .credentialRepository(credentials)
                .origins(config.origins())
                // Origem exata: sem aceitar outra porta nem subdomínios.
                .allowOriginPort(false)
                .allowOriginSubdomain(false)
                // Não pedimos atestado do fabricante; a confiança vem do PIN conferido no cadastro.
                .attestationConveyancePreference(AttestationConveyancePreference.NONE)
                .allowUntrustedAttestation(true)
                .validateSignatureCounter(true)
                // Só algoritmos que a JVM verifica sem provedores extras (ES256, EdDSA, RS256).
                .preferredPubkeyParams(List.of(PublicKeyCredentialParameters.ES256,
                        PublicKeyCredentialParameters.EdDSA, PublicKeyCredentialParameters.RS256))
                .build();
    }

    public record Options(String requestId, JsonNode publicKey, Instant expiresAt) {
    }

    public record DeviceCredential(String credentialId, Instant createdAt) {
    }

    private record PendingRegistration(UUID accountId, PublicKeyCredentialCreationOptions request, Instant expiresAt) {
    }

    private record PendingAssertion(UUID accountId, AssertionRequest request, MovementIntent intent,
                                    Instant expiresAt) {
    }

    public boolean enabled() {
        return config.enabled();
    }

    public String rpId() {
        return config.rpId();
    }

    public List<DeviceCredential> devicesOf(UUID accountId) {
        return credentials.of(accountId).stream()
                .map(c -> new DeviceCredential(c.credentialId().getBase64Url(), c.createdAt()))
                .toList();
    }

    /** Início do cadastro do aparelho. Exige PIN já configurado e conferido agora. */
    public Options startRegistration(UUID accountId, char[] pin) {
        requireEnabled();
        pins.verify(accountId, pin);
        PublicKeyCredentialCreationOptions request = relyingParty.startRegistration(StartRegistrationOptions.builder()
                .user(UserIdentity.builder()
                        .name(accountId.toString())
                        .displayName("Conta de teste Nimbo")
                        .id(credentials.userHandleOf(accountId))
                        .build())
                .authenticatorSelection(AuthenticatorSelectionCriteria.builder()
                        // Preferimos o autenticador do próprio aparelho (Face ID, digital, Windows Hello).
                        .authenticatorAttachment(AuthenticatorAttachment.PLATFORM)
                        .residentKey(ResidentKeyRequirement.DISCOURAGED)
                        .userVerification(UserVerificationRequirement.REQUIRED)
                        .build())
                .timeout(challengeTtl.toMillis())
                .build());
        String requestId = newRequestId();
        Instant expiresAt = clock.instant().plus(challengeTtl);
        purgeExpired();
        registrations.put(requestId, new PendingRegistration(accountId, request, expiresAt));
        try {
            return new Options(requestId, json.readTree(request.toCredentialsCreateJson()).get("publicKey"), expiresAt);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public DeviceCredential finishRegistration(UUID accountId, String requestId, JsonNode credential) {
        requireEnabled();
        PendingRegistration pending = takePending(registrations, requestId, accountId,
                PendingRegistration::accountId, PendingRegistration::expiresAt);
        try {
            PublicKeyCredential<com.yubico.webauthn.data.AuthenticatorAttestationResponse,
                    com.yubico.webauthn.data.ClientRegistrationExtensionOutputs> response =
                    PublicKeyCredential.parseRegistrationResponseJson(serialize(credential));
            RegistrationResult result = relyingParty.finishRegistration(FinishRegistrationOptions.builder()
                    .request(pending.request())
                    .response(response)
                    .build());
            if (!result.isUserVerified()) {
                throw failed("The device did not verify the user.");
            }
            StoredCredential stored = credentials.add(accountId, result.getKeyId().getId(),
                    result.getPublicKeyCose(), result.getSignatureCount(), clock.instant());
            return new DeviceCredential(stored.credentialId().getBase64Url(), stored.createdAt());
        } catch (RegistrationFailedException | IOException | IllegalArgumentException e) {
            throw failed("The device registration could not be verified.");
        }
    }

    /** Cria o desafio para autorizar uma movimentação específica com o aparelho. */
    public Options startAssertion(UUID accountId, MovementIntent intent) {
        requireEnabled();
        if (credentials.of(accountId).isEmpty()) {
            throw new AuthException(Code.WEBAUTHN_NOT_REGISTERED,
                    "No device is registered for this account. Use the PIN or register the device in Profile > Security.");
        }
        AssertionRequest request = relyingParty.startAssertion(StartAssertionOptions.builder()
                .username(accountId.toString())
                .userVerification(UserVerificationRequirement.REQUIRED)
                .timeout(challengeTtl.toMillis())
                .build());
        String requestId = newRequestId();
        Instant expiresAt = clock.instant().plus(challengeTtl);
        purgeExpired();
        assertions.put(requestId, new PendingAssertion(accountId, request, intent, expiresAt));
        try {
            return new Options(requestId, json.readTree(request.toCredentialsGetJson()).get("publicKey"), expiresAt);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Confere a resposta do aparelho e, só se tudo bater, emite o token para a movimentação
     * guardada no desafio.
     */
    public MovementAuthorizations.Issued finishAssertion(UUID accountId, String requestId, JsonNode credential) {
        requireEnabled();
        PendingAssertion pending = takePending(assertions, requestId, accountId,
                PendingAssertion::accountId, PendingAssertion::expiresAt);
        // Uma verificação por conta de cada vez: o contador lido e o gravado não se cruzam.
        synchronized (accountLocks.computeIfAbsent(accountId, id -> new Object())) {
            AssertionResult result;
            try {
                result = relyingParty.finishAssertion(FinishAssertionOptions.builder()
                        .request(pending.request())
                        .response(PublicKeyCredential.parseAssertionResponseJson(serialize(credential)))
                        .build());
            } catch (AssertionFailedException | IOException | IllegalArgumentException e) {
                throw failed("The device confirmation could not be verified.");
            }
            StoredCredential stored = credentials.find(result.getCredential().getCredentialId()).orElse(null);
            boolean owner = stored != null && stored.accountId().equals(accountId)
                    && result.getUsername().equals(accountId.toString());
            if (!result.isSuccess() || !owner || !result.isUserVerified() || !result.isSignatureCounterValid()) {
                throw failed("The device confirmation could not be verified.");
            }
            credentials.updateCounter(stored, result.getSignatureCount());
        }
        return authorizations.issue(pending.intent());
    }

    /** Remove um aparelho cadastrado; exige o PIN. */
    public void remove(UUID accountId, String credentialId, char[] pin) {
        pins.verify(accountId, pin);
        ByteArray id;
        try {
            id = ByteArray.fromBase64Url(credentialId == null ? "" : credentialId);
        } catch (Exception e) {
            throw notFound();
        }
        if (!credentials.remove(accountId, id)) {
            throw notFound();
        }
    }

    private void requireEnabled() {
        if (!config.enabled()) {
            throw new AuthException(Code.WEBAUTHN_DISABLED, "Device confirmation is disabled on this server.");
        }
    }

    private <T> T takePending(Map<String, T> pendings, String requestId, UUID accountId,
                              java.util.function.Function<T, UUID> owner,
                              java.util.function.Function<T, Instant> expiry) {
        // remove() garante o uso único mesmo com duas respostas simultâneas para o mesmo desafio.
        T pending = requestId == null ? null : pendings.remove(requestId);
        if (pending == null || !owner.apply(pending).equals(accountId)
                || !clock.instant().isBefore(expiry.apply(pending))) {
            throw new AuthException(Code.WEBAUTHN_CHALLENGE_INVALID,
                    "The device challenge is unknown, expired or already used. Start again.");
        }
        return pending;
    }

    private void purgeExpired() {
        Instant now = clock.instant();
        registrations.values().removeIf(p -> !now.isBefore(p.expiresAt()));
        assertions.values().removeIf(p -> !now.isBefore(p.expiresAt()));
    }

    private String serialize(JsonNode credential) throws JsonProcessingException {
        if (credential == null || !credential.isObject()) {
            throw new IllegalArgumentException("credential must be a JSON object");
        }
        return json.writeValueAsString(credential);
    }

    private String newRequestId() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static AuthException failed(String message) {
        return new AuthException(Code.WEBAUTHN_FAILED, message + " Nothing was authorized. You can use the PIN.");
    }

    private static AuthException notFound() {
        return new AuthException(Code.WEBAUTHN_CREDENTIAL_NOT_FOUND, "This device is not registered on this account.");
    }

    record StoredCredential(UUID accountId, ByteArray credentialId, ByteArray userHandle, ByteArray publicKeyCose,
                            long signatureCount, Instant createdAt) {
    }

    /**
     * Credenciais em memória no formato que a Yubico consulta. O "username" é o ID da conta e o
     * user handle é aleatório, sem dados pessoais.
     */
    private final class MemoryCredentials implements CredentialRepository {
        private final Map<UUID, ByteArray> handles = new ConcurrentHashMap<>();
        private final Map<ByteArray, UUID> accountsByHandle = new ConcurrentHashMap<>();
        private final Map<ByteArray, StoredCredential> byId = new ConcurrentHashMap<>();

        ByteArray userHandleOf(UUID accountId) {
            return handles.computeIfAbsent(accountId, id -> {
                byte[] bytes = new byte[32];
                random.nextBytes(bytes);
                ByteArray handle = new ByteArray(bytes);
                accountsByHandle.put(handle, id);
                return handle;
            });
        }

        List<StoredCredential> of(UUID accountId) {
            return byId.values().stream()
                    .filter(c -> c.accountId().equals(accountId))
                    .sorted(java.util.Comparator.comparing(StoredCredential::createdAt))
                    .toList();
        }

        Optional<StoredCredential> find(ByteArray credentialId) {
            return Optional.ofNullable(byId.get(credentialId));
        }

        StoredCredential add(UUID accountId, ByteArray credentialId, ByteArray publicKeyCose, long counter,
                             Instant createdAt) {
            StoredCredential stored = new StoredCredential(accountId, credentialId, userHandleOf(accountId),
                    publicKeyCose, counter, createdAt);
            // Um mesmo ID de credencial nunca troca de dono.
            if (byId.putIfAbsent(credentialId, stored) != null) {
                throw failed("This device credential is already registered.");
            }
            return stored;
        }

        void updateCounter(StoredCredential stored, long counter) {
            byId.computeIfPresent(stored.credentialId(), (id, current) -> new StoredCredential(current.accountId(),
                    id, current.userHandle(), current.publicKeyCose(), counter, current.createdAt()));
        }

        boolean remove(UUID accountId, ByteArray credentialId) {
            StoredCredential current = byId.get(credentialId);
            return current != null && current.accountId().equals(accountId) && byId.remove(credentialId, current);
        }

        @Override
        public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username) {
            UUID accountId = parse(username);
            if (accountId == null) {
                return Set.of();
            }
            return of(accountId).stream()
                    .map(c -> PublicKeyCredentialDescriptor.builder().id(c.credentialId()).build())
                    .collect(Collectors.toSet());
        }

        @Override
        public Optional<ByteArray> getUserHandleForUsername(String username) {
            UUID accountId = parse(username);
            return accountId == null ? Optional.empty() : Optional.ofNullable(handles.get(accountId));
        }

        @Override
        public Optional<String> getUsernameForUserHandle(ByteArray userHandle) {
            return Optional.ofNullable(accountsByHandle.get(userHandle)).map(UUID::toString);
        }

        @Override
        public Optional<RegisteredCredential> lookup(ByteArray credentialId, ByteArray userHandle) {
            return find(credentialId)
                    .filter(c -> c.userHandle().equals(userHandle))
                    .map(MemoryCredentials::registered);
        }

        @Override
        public Set<RegisteredCredential> lookupAll(ByteArray credentialId) {
            return find(credentialId).map(MemoryCredentials::registered).map(Set::of).orElse(Set.of());
        }

        private static RegisteredCredential registered(StoredCredential c) {
            return RegisteredCredential.builder()
                    .credentialId(c.credentialId())
                    .userHandle(c.userHandle())
                    .publicKeyCose(c.publicKeyCose())
                    .signatureCount(c.signatureCount())
                    .build();
        }

        private static UUID parse(String username) {
            try {
                return UUID.fromString(username);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }
}
