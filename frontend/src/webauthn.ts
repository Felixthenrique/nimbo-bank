// WebAuthn com a API nativa do navegador. O servidor gera as opções (desafio, RP ID) e confere
// a resposta; aqui só convertemos base64url <-> ArrayBuffer e chamamos navigator.credentials.
// A biometria nunca sai do aparelho: o sistema operacional confere a pessoa e o autenticador
// assina o desafio. Nada é chamado sem um toque explícito do usuário.

export type DeviceSupport =
  | { ok: true }
  | {
      ok: false;
      reason: "no_api" | "insecure" | "no_platform" | "wrong_host";
      message: string;
    };

/**
 * Confere se dá para usar a biometria do aparelho aqui: API presente, contexto seguro, autenticador
 * de plataforma com verificação do usuário e o mesmo host configurado como RP ID no servidor.
 */
export async function deviceSupport(rpId: string): Promise<DeviceSupport> {
  if (
    typeof window === "undefined" ||
    typeof window.PublicKeyCredential === "undefined" ||
    !navigator.credentials
  ) {
    return {
      ok: false,
      reason: "no_api",
      message: "Este navegador não oferece biometria para sites. Use o PIN.",
    };
  }
  if (!window.isSecureContext) {
    return {
      ok: false,
      reason: "insecure",
      message:
        "A biometria exige uma conexão segura (HTTPS ou localhost). Use o PIN.",
    };
  }
  if (location.hostname !== rpId) {
    return {
      ok: false,
      reason: "wrong_host",
      message: `Para usar a biometria nesta demonstração, abra o app pelo endereço ${location.protocol}//${rpId}${
        location.port ? `:${location.port}` : ""
      }. Pelo IP ela não funciona.`,
    };
  }
  let available = false;
  try {
    available =
      await PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable();
  } catch {
    available = false;
  }
  if (!available) {
    return {
      ok: false,
      reason: "no_platform",
      message:
        "Este aparelho não tem Face ID, digital ou bloqueio de tela disponível para sites. Use o PIN.",
    };
  }
  return { ok: true };
}

/** Resultado de uma chamada ao autenticador. "cancelled" cobre cancelar, tempo esgotado e recusa. */
export type DeviceResult =
  | { ok: true; credential: Record<string, unknown> }
  | { ok: false; cancelled: boolean };

export async function createDeviceCredential(
  publicKey: Record<string, unknown>,
): Promise<DeviceResult> {
  try {
    const credential = (await navigator.credentials.create({
      publicKey: toCreationOptions(publicKey),
    })) as PublicKeyCredential | null;
    return credential
      ? { ok: true, credential: registrationJson(credential) }
      : { ok: false, cancelled: true };
  } catch (e) {
    return { ok: false, cancelled: isCancel(e) };
  }
}

export async function getDeviceAssertion(
  publicKey: Record<string, unknown>,
  signal?: AbortSignal,
): Promise<DeviceResult> {
  try {
    const credential = (await navigator.credentials.get({
      publicKey: toRequestOptions(publicKey),
      ...(signal ? { signal } : {}),
    })) as PublicKeyCredential | null;
    return credential
      ? { ok: true, credential: assertionJson(credential) }
      : { ok: false, cancelled: true };
  } catch (e) {
    return { ok: false, cancelled: isCancel(e) };
  }
}

function isCancel(e: unknown): boolean {
  return (
    e instanceof DOMException &&
    (e.name === "NotAllowedError" || e.name === "AbortError")
  );
}

// Conversões

export function fromBase64Url(text: string): ArrayBuffer {
  const base64 = text.replace(/-/g, "+").replace(/_/g, "/");
  const padded = base64 + "=".repeat((4 - (base64.length % 4)) % 4);
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes.buffer;
}

export function toBase64Url(buffer: ArrayBuffer | ArrayBufferView): string {
  const bytes =
    buffer instanceof ArrayBuffer
      ? new Uint8Array(buffer)
      : new Uint8Array(buffer.buffer, buffer.byteOffset, buffer.byteLength);
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary)
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "");
}

type Descriptor = { id: string; type: string; transports?: string[] };

function descriptors(
  list: unknown,
): PublicKeyCredentialDescriptor[] | undefined {
  if (!Array.isArray(list)) return undefined;
  return (list as Descriptor[]).map((d) => ({
    id: fromBase64Url(d.id),
    type: "public-key",
    ...(d.transports
      ? { transports: d.transports as AuthenticatorTransport[] }
      : {}),
  }));
}

export function toCreationOptions(
  json: Record<string, unknown>,
): PublicKeyCredentialCreationOptions {
  const user = json.user as { id: string; name: string; displayName: string };
  return {
    ...(json as unknown as PublicKeyCredentialCreationOptions),
    challenge: fromBase64Url(json.challenge as string),
    user: { ...user, id: fromBase64Url(user.id) },
    excludeCredentials: descriptors(json.excludeCredentials) ?? [],
  };
}

export function toRequestOptions(
  json: Record<string, unknown>,
): PublicKeyCredentialRequestOptions {
  return {
    ...(json as unknown as PublicKeyCredentialRequestOptions),
    challenge: fromBase64Url(json.challenge as string),
    allowCredentials: descriptors(json.allowCredentials) ?? [],
  };
}

function base(credential: PublicKeyCredential) {
  return {
    id: credential.id,
    rawId: toBase64Url(credential.rawId),
    type: credential.type,
    authenticatorAttachment: credential.authenticatorAttachment ?? undefined,
    clientExtensionResults: credential.getClientExtensionResults?.() ?? {},
  };
}

function registrationJson(
  credential: PublicKeyCredential,
): Record<string, unknown> {
  const response = credential.response as AuthenticatorAttestationResponse;
  return {
    ...base(credential),
    response: {
      clientDataJSON: toBase64Url(response.clientDataJSON),
      attestationObject: toBase64Url(response.attestationObject),
      transports: response.getTransports?.() ?? [],
    },
  };
}

function assertionJson(
  credential: PublicKeyCredential,
): Record<string, unknown> {
  const response = credential.response as AuthenticatorAssertionResponse;
  return {
    ...base(credential),
    response: {
      clientDataJSON: toBase64Url(response.clientDataJSON),
      authenticatorData: toBase64Url(response.authenticatorData),
      signature: toBase64Url(response.signature),
      userHandle: response.userHandle
        ? toBase64Url(response.userHandle)
        : undefined,
    },
  };
}
