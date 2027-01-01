import { MAX_CENTS, formatBRL } from "./money";
import type { PixKeyType } from "./pix";
import {
  rememberPendingPix,
  forgetPendingPix,
  pendingPixRecord,
} from "./pendingPix";

export type TransactionType =
  | "INITIAL_BALANCE"
  | "DEPOSIT"
  | "WITHDRAWAL"
  | "TRANSFER_OUT"
  | "TRANSFER_IN"
  | "LOAN_DISBURSEMENT"
  | "LOAN_REPAYMENT"
  | "CARD_PAYMENT"
  | "CARD_ANTICIPATION"
  | "RESERVE_SAVE"
  | "RESERVE_REDEEM";

export interface Transaction {
  transactionId: string;
  type: TransactionType;
  amountCents: number;
  balanceAfterCents: number;
  counterpartyAccountId: string | null;
  timestamp: string;
  // Preenchidos só em transferências. O nome é fictício.
  counterpartyName?: string | null;
  pixKeyType?: PixKeyType | null;
  pixKey?: string | null;
  description?: string | null;
}

export interface Statement {
  accountId: string;
  holderName?: string;
  balanceCents: number;
  transactions: Transaction[];
}

export interface StatementPage extends Statement {
  nextCursor: string | null;
}

export interface StatementPageOptions {
  limit?: number;
  before?: string;
  from?: string;
  until?: string;
  q?: string;
  signal?: AbortSignal;
}

export interface PixKey {
  keyId: string;
  type: PixKeyType;
  value: string;
  createdAt: string;
}

/**
 * Destinatário encontrado pela chave: nome fictício, chave e keyId, nunca o ID da conta.
 * O keyId identifica o registro consultado e precisa ir junto na confirmação.
 */
export interface PixRecipient {
  keyId: string;
  holderName: string;
  keyType: PixKeyType;
  key: string;
}

export interface DemoRecipient {
  holderName: string;
  keys: PixKey[];
}

/** Usuário da sessão atual. O ID da conta é só referência para o dono; não serve para entrar. */
export interface SessionUser {
  accountId: string;
  email: string;
  holderName: string;
  guestExpiresAt?: string;
}

export interface Registration {
  email: string;
  holderName: string;
  password: string;
  passwordConfirmation: string;
}

export type ErrorKind =
  // Login e sessão.
  | "unauthenticated"
  | "forbidden"
  | "credentials"
  | "throttled"
  | "email_taken"
  | "network"
  | "not_found"
  | "recipient_not_found"
  | "insufficient_funds"
  | "self_transfer"
  | "limit"
  | "invalid"
  | "pix_key_not_found"
  | "pix_key_changed"
  | "pix_key_invalid"
  | "pix_key_ambiguous"
  | "pix_key_taken"
  | "pix_key_limit"
  // Confirmação de movimentação (PIN e aparelho).
  | "pin_incorrect"
  | "pin_locked"
  | "pin_not_configured"
  | "pin_invalid"
  | "authorization"
  | "device_failed"
  | "device_unavailable"
  | "server";

export class ApiError extends Error {
  pendingPixId?: string;
  // Código estável da API (por exemplo CSRF_INVALID), quando a resposta traz um.
  code = "";

  constructor(
    readonly kind: ErrorKind,
    message: string,
    // true quando não dá para saber se o servidor executou a operação.
    readonly uncertain = false,
    readonly detail = "",
    // Tentativas restantes ou segundos de bloqueio, quando a API informa.
    readonly info: {
      remainingAttempts?: number;
      retryAfterSeconds?: number;
    } = {},
  ) {
    super(message);
    this.name = "ApiError";
  }
}

/** Movimentação a confirmar. A autorização emitida vale só para este conteúdo exato. */
export type MovementOperation =
  | {
      type: "PIX";
      key: string;
      keyType?: PixKeyType;
      keyId: string;
      amountCents: number;
      description?: string;
    }
  | { type: "TRANSFER"; toAccountId: string; amountCents: number }
  | {
      type: "WITHDRAWAL" | "RESERVE_SAVE" | "RESERVE_REDEEM";
      amountCents: number;
    }
  | { type: "CARD_ISSUE" | "CARD_DETAILS" | "CARD_LOCK" | "CARD_UNLOCK" }
  | {
      type: "CARD_PURCHASE";
      amountCents: number;
      description: string;
      installments: number;
      toAccountId?: string;
    }
  | { type: "CARD_PAYMENT"; amountCents: number; description: string }
  | { type: "CARD_ANTICIPATION"; amountCents: number; toAccountId: string }
  | { type: "LOAN_CONTRACT"; amountCents: number; toAccountId: string }
  | {
      type: "LOAN_REPAYMENT";
      amountCents: number;
      toAccountId: string;
      installments: number;
    };

export interface DeviceCredential {
  credentialId: string;
  createdAt: string;
}

export interface SecurityStatus {
  pinConfigured: boolean;
  pinLocked: boolean;
  retryAfterSeconds: number | null;
  remainingAttempts: number;
  device: { enabled: boolean; rpId: string; credentials: DeviceCredential[] };
}

export interface Authorization {
  token: string;
  expiresAt: string;
  method: "PIN" | "WEBAUTHN" | "RECENT_PURCHASE";
}

/** Opções do WebAuthn geradas pelo servidor (JSON, binários em base64url). */
export interface DeviceOptions {
  requestId: string;
  publicKey: Record<string, unknown>;
  expiresAt: string;
}

// Header que leva o token de autorização nas rotas que tiram dinheiro da conta.
export const AUTH_HEADER = "X-Nimbo-Authorization";

// Todas as chamadas passam pelo proxy do Vite (/api -> localhost:8080).
const BASE = "/api";
const TIMEOUT_MS = 15_000;

const UUID_RE =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isUuid(value: string): boolean {
  return UUID_RE.test(value.trim());
}

// Sessão: o login vive num cookie HttpOnly que o JavaScript nem enxerga. O token CSRF fica só
// nesta variável (memória da aba), nunca no localStorage nem na URL, e é trocado a cada login/logout.
interface CsrfToken {
  headerName: string;
  token: string;
}

let csrf: CsrfToken | null = null;
let csrfLoading: Promise<CsrfToken> | null = null;
const sessionEndListeners = new Set<() => void>();

/** Avisa quando a API responde que não há sessão (expirou, logout em outra aba, servidor reiniciado). */
export function onSessionEnd(listener: () => void): () => void {
  sessionEndListeners.add(listener);
  return () => sessionEndListeners.delete(listener);
}

/** Esquece o token CSRF; o próximo envio busca outro em GET /auth/csrf. */
export function forgetCsrf() {
  csrf = null;
}

async function csrfToken(): Promise<CsrfToken> {
  if (csrf) return csrf;
  // Várias mutações ao mesmo tempo compartilham uma única busca.
  csrfLoading ??= fetchCsrf().finally(() => {
    csrfLoading = null;
  });
  return csrfLoading;
}

async function fetchCsrf(): Promise<CsrfToken> {
  let res: Response;
  try {
    res = await fetch(BASE + "/auth/csrf", {
      credentials: "same-origin",
      cache: "no-store",
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
  } catch {
    // Nada foi enviado ainda: a operação em si não chegou a sair.
    throw new ApiError(
      "network",
      "Sem resposta do servidor. Verifique sua conexão e se a API está rodando.",
    );
  }
  const body: unknown = await res.json().catch(() => null);
  if (!res.ok) throw toApiError(res.status, body, false);
  const data = body as Partial<CsrfToken> | null;
  if (typeof data?.headerName !== "string" || typeof data.token !== "string") {
    throw new ApiError(
      "server",
      "O servidor não conseguiu responder. Verifique se a API está rodando e tente de novo.",
    );
  }
  csrf = { headerName: data.headerName, token: data.token };
  return csrf;
}

async function request<T>(
  path: string,
  init: RequestInit = {},
  token?: string,
  retried = false,
  movementKey?: string,
): Promise<T> {
  const mutation = (init.method ?? "GET") !== "GET";
  const headers: Record<string, string> = {};
  if (init.body) headers["Content-Type"] = "application/json";
  // O token vai só no header, nunca na URL, e não é guardado em lugar nenhum.
  if (token) headers[AUTH_HEADER] = token;
  if (movementKey) headers["Idempotency-Key"] = movementKey;
  // Toda mutação (inclusive login, cadastro e logout) leva o token CSRF da sessão.
  if (mutation) {
    // Com o token já em memória o envio sai na hora, sem esperar outra volta do event loop.
    const current = csrf ?? (await csrfToken());
    headers[current.headerName] = current.token;
  }
  let res: Response;
  try {
    const timeout = AbortSignal.timeout(TIMEOUT_MS);
    // Keep the deadline and the caller's cancellation (for example, an obsolete statement filter).
    const signal = init.signal
      ? AbortSignal.any([init.signal, timeout])
      : timeout;
    res = await fetch(BASE + path, {
      ...init,
      headers: Object.keys(headers).length ? headers : undefined,
      // Cookie de sessão só para a mesma origem (o proxy do Vite); respostas privadas sem cache.
      credentials: "same-origin",
      cache: "no-store",
      signal,
    });
  } catch {
    // A chave da movimentação fica guardada para consultar o mesmo resultado após falha.
    throw new ApiError(
      "network",
      "Sem resposta do servidor. Verifique sua conexão e se a API está rodando.",
      mutation,
    );
  }

  if (res.status === 204) return undefined as T;
  if (res.ok) {
    try {
      return (await res.json()) as T;
    } catch {
      throw new ApiError(
        "server",
        "A resposta chegou incompleta. Confira o resultado da operação.",
        mutation,
      );
    }
  }

  const body = await res.json().catch(() => null);
  const error = toApiError(res.status, body, mutation);
  // Token CSRF velho (sessão trocada ou expirada): o servidor recusou antes de executar,
  // então dá para buscar outro token e tentar uma única vez de novo.
  if (error.code === "CSRF_INVALID" && mutation && !retried) {
    forgetCsrf();
    return request<T>(path, init, token, true, movementKey);
  }
  if (error.kind === "unauthenticated") {
    forgetCsrf();
    sessionEndListeners.forEach((listener) => listener());
  }
  throw error;
}

function toApiError(
  status: number,
  body: unknown,
  mutation: boolean,
): ApiError {
  const code =
    typeof body === "object" && body && "code" in body ? String(body.code) : "";
  const error = describeError(status, code, body, mutation);
  error.code = code;
  return error;
}

function describeError(
  status: number,
  code: string,
  body: unknown,
  mutation: boolean,
): ApiError {
  const detail =
    typeof body === "object" && body && "detail" in body
      ? String(body.detail)
      : "";

  switch (code) {
    // Login e sessão. As mensagens não dizem se o e-mail tem cadastro.
    case "GUEST_SESSION_EXPIRED":
      return new ApiError(
        "unauthenticated",
        "Seu acesso temporário terminou. Experimente novamente ou crie uma conta de teste.",
        false,
        detail,
      );
    case "AUTHENTICATION_REQUIRED":
      return new ApiError(
        "unauthenticated",
        "Sua sessão terminou. Entre de novo para continuar.",
        false,
        detail,
      );
    case "ACCESS_DENIED":
      return new ApiError(
        "forbidden",
        "Esta conta não pertence à sessão atual.",
        false,
        detail,
      );
    case "CSRF_INVALID":
      return new ApiError(
        "forbidden",
        "A proteção da sessão expirou. Recarregue a página e tente de novo.",
        false,
        detail,
      );
    case "INVALID_CREDENTIALS":
      return new ApiError(
        "credentials",
        "E-mail ou senha incorretos.",
        false,
        detail,
      );
    case "LOGIN_THROTTLED": {
      const seconds = numberProp(body, "retryAfterSeconds");
      return new ApiError(
        "throttled",
        `Muitas tentativas de entrar. Aguarde${waitText(seconds) || " um pouco"} e tente de novo.`,
        false,
        detail,
        { retryAfterSeconds: seconds },
      );
    }
    case "REGISTRATION_THROTTLED": {
      const seconds = numberProp(body, "retryAfterSeconds");
      return new ApiError(
        "throttled",
        `Muitas contas de teste criadas a partir deste computador. Aguarde${waitText(seconds) || " um pouco"}.`,
        false,
        detail,
        { retryAfterSeconds: seconds },
      );
    }
    case "DEMO_CAPACITY_REACHED":
      return new ApiError(
        "throttled",
        "A demonstração pública atingiu sua capacidade de novas contas. Tente novamente mais tarde.",
        false,
        detail,
      );
    case "DEMO_RECIPIENT_LIMIT_REACHED":
      return new ApiError(
        "throttled",
        "Limite de destinatários de teste atingido. Use um destinatário já cadastrado ou tente mais tarde.",
        false,
        detail,
      );
    case "EXISTING_SESSION":
      return new ApiError(
        "invalid",
        "Saia da conta atual antes de iniciar um acesso temporário.",
        false,
        detail,
      );
    case "REGISTRATION_REJECTED":
      return new ApiError(
        "email_taken",
        "Não foi possível criar a conta com esse e-mail. Escolha outro endereço interno @nimbo.com.",
        false,
        detail,
      );
    case "INVALID_EMAIL":
      return new ApiError(
        "invalid",
        "Use um endereço interno @nimbo.com.",
        false,
        detail,
      );
    case "INVALID_NAME":
      return new ApiError(
        "invalid",
        "O nome precisa ter de 2 a 60 letras (espaço, apóstrofo, hífen e ponto são aceitos).",
        false,
        detail,
      );
    case "INVALID_PASSWORD":
      return new ApiError(
        "invalid",
        "A senha precisa ter de 8 a 16 caracteres, sem ser só números nem igual ao e-mail.",
        false,
        detail,
      );
    case "PASSWORD_CONFIRMATION_MISMATCH":
      return new ApiError(
        "invalid",
        "As duas senhas digitadas não são iguais.",
        false,
        detail,
      );
    case "IDEMPOTENCY_KEY_REQUIRED":
      return new ApiError(
        "invalid",
        "Não foi possível identificar a operação. Recarregue a página.",
        false,
        detail,
      );
    case "IDEMPOTENCY_CONFLICT":
      return new ApiError(
        "invalid",
        "O identificador já pertence a outra operação. Confira o extrato.",
        true,
        detail,
      );
    case "INSUFFICIENT_RESERVE":
      return new ApiError(
        "insufficient_funds",
        "Você não tem esse valor guardado na reserva.",
        false,
        detail,
      );
    case "INSUFFICIENT_FUNDS":
      return new ApiError(
        "insufficient_funds",
        "Saldo insuficiente para esta operação.",
        false,
        detail,
      );
    case "TEMPORARY_DEMO_ISOLATION":
      return new ApiError(
        "invalid",
        "O acesso temporário só movimenta valores entre seus próprios destinatários de exemplo. Use a opção de gerar destinatário.",
        false,
        detail,
      );
    case "SELF_TRANSFER":
      return new ApiError(
        "self_transfer",
        "Não é possível transferir para a própria conta.",
        false,
        detail,
      );
    case "BALANCE_LIMIT_EXCEEDED":
      return new ApiError(
        "limit",
        `A operação passaria do saldo máximo permitido (${formatBRL(MAX_CENTS)}).`,
        false,
        detail,
      );
    case "PIX_KEY_NOT_FOUND":
      return new ApiError(
        "pix_key_not_found",
        "Nenhuma conta usa essa chave Pix neste simulador.",
        false,
        detail,
      );
    // Nos dois casos nada foi debitado; a saída é consultar o destinatário de novo.
    case "PIX_KEY_CHANGED":
      return new ApiError(
        "pix_key_changed",
        "Essa chave Pix foi removida ou recadastrada depois da consulta. Nada foi enviado. Busque o destinatário de novo.",
        false,
        detail,
      );
    case "PIX_KEY_ID_REQUIRED":
      return new ApiError(
        "pix_key_changed",
        "Faltou a consulta do destinatário. Nada foi enviado. Busque o destinatário de novo.",
        false,
        detail,
      );
    case "INVALID_PIX_KEY":
      return new ApiError(
        "pix_key_invalid",
        "Chave Pix inválida. Confira o formato.",
        false,
        detail,
      );
    case "AMBIGUOUS_PIX_KEY":
      return new ApiError(
        "pix_key_ambiguous",
        "Esses 11 dígitos podem ser um CPF ou um celular. Escolha o tipo da chave.",
        false,
        detail,
      );
    case "PIX_KEY_ALREADY_REGISTERED":
      return new ApiError(
        "pix_key_taken",
        "Essa chave já está cadastrada no simulador.",
        false,
        detail,
      );
    case "TEMPORARY_DEMO_RANDOM_KEY_ONLY":
      return new ApiError(
        "invalid",
        "No acesso temporário, gere uma chave aleatória para testar o Pix.",
        false,
        detail,
      );
    case "PIX_KEY_LIMIT_REACHED":
      return new ApiError(
        "pix_key_limit",
        "Cada conta pode ter no máximo 5 chaves Pix.",
        false,
        detail,
      );
    case "CREDIT_INVALID_REQUEST":
      return new ApiError(
        "invalid",
        "Confira os dados e os valores informados.",
        false,
        detail,
      );
    case "CREDIT_NOT_FOUND":
      return new ApiError(
        "not_found",
        "Cartão, fatura ou empréstimo não encontrado.",
        false,
        detail,
      );
    case "CREDIT_CONFLICT":
      return new ApiError(
        "invalid",
        "A condição mudou ou esta operação já foi concluída. Atualize os dados antes de continuar.",
        false,
        detail,
      );
    case "CREDIT_CATALOG_UNAVAILABLE":
      return new ApiError(
        "limit",
        "Nenhuma compra cabe no seu limite disponível.",
        false,
        detail,
      );
    case "CREDIT_DECLINED":
      return new ApiError(
        "limit",
        "Não foi possível liberar a operação com as condições atuais. Confira seu limite, saldo e compromissos.",
        false,
        detail,
      );
    case "INVALID_DESCRIPTION":
      return new ApiError(
        "invalid",
        "A descrição precisa ter até 140 caracteres, sem quebras de linha.",
        false,
        detail,
      );
    case "PIN_INCORRECT": {
      const left = numberProp(body, "remainingAttempts");
      const tail =
        left === undefined
          ? ""
          : left === 1
            ? " Resta 1 tentativa."
            : ` Restam ${left} tentativas.`;
      return new ApiError(
        "pin_incorrect",
        `PIN incorreto.${tail}`,
        false,
        detail,
        { remainingAttempts: left },
      );
    }
    case "PIN_LOCKED": {
      const seconds = numberProp(body, "retryAfterSeconds");
      return new ApiError(
        "pin_locked",
        `Muitas tentativas erradas. Por segurança, a confirmação está bloqueada${waitText(seconds)}.`,
        false,
        detail,
        { retryAfterSeconds: seconds },
      );
    }
    case "PIN_NOT_CONFIGURED":
      return new ApiError(
        "pin_not_configured",
        "Cadastre o PIN de movimentação antes de confirmar.",
        false,
        detail,
      );
    case "PIN_ALREADY_CONFIGURED":
      return new ApiError(
        "pin_invalid",
        "Esta conta já tem um PIN. Para trocar, informe o PIN atual.",
        false,
        detail,
      );
    case "INVALID_PIN_FORMAT":
      return new ApiError(
        "pin_invalid",
        "O PIN precisa ter exatamente 6 dígitos.",
        false,
        detail,
      );
    case "WEAK_PIN":
      return new ApiError(
        "pin_invalid",
        "Evite dígitos repetidos, sequências e padrões como 111111, 123456, 121212, 123123 e 112233.",
        false,
        detail,
      );
    case "PIN_CONFIRMATION_MISMATCH":
      return new ApiError(
        "pin_invalid",
        "Os dois PINs digitados não são iguais.",
        false,
        detail,
      );
    // A autorização não serviu: o servidor recusou antes de mexer no saldo.
    case "RECENT_PURCHASE_REQUIRED":
      return new ApiError(
        "authorization",
        "Confirme sua primeira compra com o PIN.",
        false,
        detail,
      );
    case "AUTHORIZATION_REQUIRED":
    case "AUTHORIZATION_INVALID":
    case "AUTHORIZATION_MISMATCH":
      return new ApiError(
        "authorization",
        "A confirmação não vale para esta operação. Nada foi enviado. Confirme de novo.",
        false,
        detail,
      );
    case "AUTHORIZATION_EXPIRED":
      return new ApiError(
        "authorization",
        "A confirmação expirou. Nada foi enviado. Confirme de novo.",
        false,
        detail,
      );
    case "AUTHORIZATION_ALREADY_USED":
      return new ApiError(
        "authorization",
        "Essa confirmação já foi usada. Nada foi enviado de novo.",
        false,
        detail,
      );
    case "WEBAUTHN_FAILED":
    case "WEBAUTHN_CHALLENGE_INVALID":
      return new ApiError(
        "device_failed",
        "Não foi possível confirmar com o aparelho. Use o PIN.",
        false,
        detail,
      );
    case "WEBAUTHN_NOT_REGISTERED":
    case "WEBAUTHN_DISABLED":
      return new ApiError(
        "device_unavailable",
        "A biometria do aparelho não está disponível para esta conta. Use o PIN.",
        false,
        detail,
      );
  }
  if (status === 429) {
    return new ApiError(
      "throttled",
      "Muitas solicitações. Aguarde um pouco e tente novamente.",
      false,
      detail,
    );
  }
  if (status === 404) {
    return new ApiError("not_found", "Conta não encontrada.", false, detail);
  }
  if (status >= 400 && status < 500) {
    return new ApiError(
      "invalid",
      "Os dados enviados foram recusados. Revise e tente de novo.",
      false,
      detail,
    );
  }
  // Um 5xx vindo do proxy costuma significar que a API está fora do ar.
  return new ApiError(
    "server",
    "O servidor não conseguiu responder. Verifique se a API está rodando e tente de novo.",
    mutation,
    detail,
  );
}

function numberProp(body: unknown, name: string): number | undefined {
  if (typeof body !== "object" || !body || !(name in body)) return undefined;
  const value = (body as Record<string, unknown>)[name];
  return typeof value === "number" ? value : undefined;
}

function waitText(seconds?: number): string {
  if (!seconds) return "";
  if (seconds < 60) return ` por ${seconds} s`;
  const minutes = Math.ceil(seconds / 60);
  return ` por cerca de ${minutes} min`;
}

// Segurança: PIN de movimentação e aparelho (WebAuthn). O PIN só vai no corpo JSON.

export function getSecurity(accountId: string): Promise<SecurityStatus> {
  return request<SecurityStatus>(`/accounts/${accountId}/security`);
}

export function createPin(
  accountId: string,
  pin: string,
  pinConfirmation: string,
): Promise<SecurityStatus> {
  return post<SecurityStatus>(`/accounts/${accountId}/security/pin`, {
    pin,
    pinConfirmation,
  });
}

export function changePin(
  accountId: string,
  currentPin: string,
  newPin: string,
  newPinConfirmation: string,
): Promise<SecurityStatus> {
  return request<SecurityStatus>(`/accounts/${accountId}/security/pin`, {
    method: "PUT",
    body: JSON.stringify({ currentPin, newPin, newPinConfirmation }),
  });
}

/** Confere o PIN e recebe um token que vale só para esta movimentação, uma vez. */
export function authorizeWithPin(
  accountId: string,
  pin: string,
  operation: MovementOperation,
): Promise<Authorization> {
  return post<Authorization>(`/accounts/${accountId}/security/authorizations`, {
    pin,
    operation,
  });
}

/** Requests a one-use token only for a purchase already accepted in the budget dialog. */
export function authorizeRecentPurchase(
  accountId: string,
  operation: Extract<MovementOperation, { type: "CARD_PURCHASE" }>,
): Promise<Authorization> {
  return post<Authorization>(
    `/accounts/${accountId}/security/purchase-authorizations`,
    { operation },
  );
}

export function deviceRegistrationOptions(
  accountId: string,
  pin: string,
): Promise<DeviceOptions> {
  return post<DeviceOptions>(
    `/accounts/${accountId}/security/webauthn/registration-options`,
    { pin },
  );
}

export function registerDevice(
  accountId: string,
  requestId: string,
  credential: unknown,
): Promise<DeviceCredential> {
  return post<DeviceCredential>(
    `/accounts/${accountId}/security/webauthn/registrations`,
    { requestId, credential },
  );
}

export function deviceAuthenticationOptions(
  accountId: string,
  operation: MovementOperation,
): Promise<DeviceOptions> {
  return post<DeviceOptions>(
    `/accounts/${accountId}/security/webauthn/authentication-options`,
    { operation },
  );
}

/** O servidor confere a assinatura do aparelho e só então emite a autorização. */
export function authorizeWithDevice(
  accountId: string,
  requestId: string,
  credential: unknown,
): Promise<Authorization> {
  return post<Authorization>(
    `/accounts/${accountId}/security/webauthn/authorizations`,
    { requestId, credential },
  );
}

export function removeDevice(
  accountId: string,
  credentialId: string,
  pin: string,
): Promise<void> {
  return post<void>(
    `/accounts/${accountId}/security/webauthn/credentials/removal`,
    { credentialId, pin },
  );
}

export function listPixKeys(accountId: string): Promise<PixKey[]> {
  return request<PixKey[]>(`/accounts/${accountId}/pix-keys`);
}

/** Cadastra a chave. O tipo só é obrigatório quando a entrada é ambígua (CPF ou celular). */
export function registerPixKey(
  accountId: string,
  key: string,
  type?: PixKeyType,
): Promise<PixKey> {
  return post<PixKey>(`/accounts/${accountId}/pix-keys`, { key, type });
}

/** A chave aleatória é gerada pelo servidor. */
export function createRandomPixKey(accountId: string): Promise<PixKey> {
  return post<PixKey>(`/accounts/${accountId}/pix-keys/random`);
}

export function removePixKey(accountId: string, keyId: string): Promise<void> {
  return request<void>(`/accounts/${accountId}/pix-keys/${keyId}`, {
    method: "DELETE",
  });
}

export function lookupPixRecipient(
  accountId: string,
  key: string,
  type?: PixKeyType,
): Promise<PixRecipient> {
  const params = new URLSearchParams({ key });
  if (type) params.set("type", type);
  return request<PixRecipient>(
    `/accounts/${accountId}/pix/recipient?${params}`,
  );
}

/**
 * Envia o Pix para o registro consultado; o keyId vem de lookupPixRecipient. O token vem da
 * confirmação (PIN ou aparelho) para exatamente estes dados.
 */
export function sendPix(
  accountId: string,
  pix: {
    key: string;
    keyType?: PixKeyType;
    keyId: string;
    amountCents: number;
    description?: string;
  },
  token: string,
): Promise<Transaction> {
  return movementPost(
    `/accounts/${accountId}/pix/transfers`,
    pix,
    token,
    accountId,
  );
}

export function createDemoRecipient(): Promise<DemoRecipient> {
  return post<DemoRecipient>("/pix/demo-recipients");
}

function post<T>(path: string, body?: unknown, token?: string): Promise<T> {
  return request<T>(
    path,
    {
      method: "POST",
      body: body === undefined ? undefined : JSON.stringify(body),
    },
    token,
  );
}

// A chave fica salva antes do POST. Se a resposta não chegar, uma nova confirmação dos
// mesmos dados usa a chave original, inclusive após recarregar a página. Só o hash dos
// dados e o UUID ficam no navegador (nenhum PIN, token, destinatário ou valor em texto).
const pendingMovements = new Map<string, string>();

// Store only the opaque fingerprint of one outstanding credit mutation. No payload, PIN,
// card details, or authorization token is persisted. A different operation must wait until
// the user checks the previous result rather than risking a duplicate contract or purchase.
const reservePendingKey = (accountId: string) =>
  "nimbo.pendingReserve." + accountId;
const creditPendingKey = (accountId: string) =>
  "nimbo.pendingCredit." + accountId;
export function hasPendingCredit(accountId: string): boolean {
  try {
    return (
      typeof window !== "undefined" &&
      localStorage.getItem(creditPendingKey(accountId)) !== null
    );
  } catch {
    return false;
  }
}
export function acknowledgeCreditPending(accountId: string) {
  // Keep the original movement fingerprint and idempotency UUID for exact retries.
  if (typeof window !== "undefined")
    localStorage.removeItem(creditPendingKey(accountId));
}
function creditMutationAccount(path: string): string | null {
  const match = /^\/accounts\/([^/]+)\/credit\/(.+)$/.exec(path);
  return match && !["loans/quote", "card/anticipation/quote"].includes(match[2])
    ? match[1]
    : null;
}

async function movementPost<T = Transaction>(
  path: string,
  body: unknown,
  token?: string,
  pixAccountId?: string,
): Promise<T> {
  const serialized = JSON.stringify(body);
  let storageKey: string;
  let key: string;
  const creditAccount = creditMutationAccount(path);
  const reserveAccount =
    /^\/accounts\/([^/]+)\/reserve\/(saves|redemptions)$/.exec(path)?.[1];

  try {
    const digest = await crypto.subtle.digest(
      "SHA-256",
      new TextEncoder().encode(path + "\n" + serialized),
    );
    storageKey =
      "nimbo.pendingMovement." +
      Array.from(new Uint8Array(digest), (b) =>
        b.toString(16).padStart(2, "0"),
      ).join("");
    if (creditAccount && typeof window !== "undefined") {
      const existing = localStorage.getItem(creditPendingKey(creditAccount));
      if (existing && existing !== storageKey) {
        throw new ApiError(
          "invalid",
          "Existe uma operação de crédito com resultado pendente. Confira suas faturas ou empréstimos antes de iniciar outra.",
          true,
        );
      }
    }
    if (reserveAccount && typeof window !== "undefined") {
      const existing = localStorage.getItem(reservePendingKey(reserveAccount));
      if (existing && existing !== storageKey) {
        throw new ApiError(
          "invalid",
          "Há uma movimentação da reserva pendente. Confira o resultado ou repita exatamente a operação anterior.",
          true,
        );
      }
    }
    key =
      (typeof window !== "undefined"
        ? localStorage.getItem(storageKey)
        : null) ??
      pendingMovements.get(storageKey) ??
      crypto.randomUUID();
    if (typeof window !== "undefined") localStorage.setItem(storageKey, key);
    pendingMovements.set(storageKey, key);
    if (pixAccountId) rememberPendingPix(pixAccountId, key, storageKey);
    if (creditAccount && typeof window !== "undefined")
      localStorage.setItem(creditPendingKey(creditAccount), storageKey);
    if (reserveAccount && typeof window !== "undefined")
      localStorage.setItem(reservePendingKey(reserveAccount), storageKey);
  } catch (e) {
    if (e instanceof ApiError) throw e;
    // Sem persistência, não arriscamos perder a identificação ao recarregar a página.
    throw new ApiError(
      "server",
      "Não foi possível guardar a identificação da operação. Nada foi enviado.",
    );
  }
  function settle() {
    clearMovement(storageKey, key);
    if (pixAccountId) forgetPendingPix(pixAccountId, key);
    if (
      creditAccount &&
      typeof window !== "undefined" &&
      localStorage.getItem(creditPendingKey(creditAccount)) === storageKey
    ) {
      localStorage.removeItem(creditPendingKey(creditAccount));
    }
    if (
      reserveAccount &&
      typeof window !== "undefined" &&
      localStorage.getItem(reservePendingKey(reserveAccount)) === storageKey
    ) {
      localStorage.removeItem(reservePendingKey(reserveAccount));
    }
  }

  try {
    const result = await request<T>(
      path,
      { method: "POST", body: serialized },
      token,
      false,
      key,
    );
    // Se a limpeza falhar, o servidor ainda reconhecerá a chave antiga na próxima tentativa.
    try {
      settle();
    } catch {
      /* preserva o comprovante já recebido */
    }
    return result;
  } catch (error) {
    // Um erro de autenticação pode ocorrer antes de o servidor verificar a chave. Mantemos
    // a identificação para que a conta possa recuperar o comprovante depois de entrar de novo.
    if (
      error instanceof ApiError &&
      !error.uncertain &&
      !["unauthenticated", "forbidden", "network"].includes(error.kind)
    ) {
      try {
        settle();
      } catch {
        /* não substitui o erro original */
      }
    }
    if (pixAccountId && error instanceof ApiError && error.uncertain)
      error.pendingPixId = key;
    throw error;
  }
}

function clearMovement(storageKey: string, key: string) {
  if (pendingMovements.get(storageKey) === key)
    pendingMovements.delete(storageKey);
  if (
    typeof window !== "undefined" &&
    localStorage.getItem(storageKey) === key
  ) {
    localStorage.removeItem(storageKey);
  }
}

/** Consulta o comprovante usando só o identificador; não solicita PIN nem movimenta saldo. */
export async function checkPendingPix(
  accountId: string,
  id: string,
): Promise<Transaction | null> {
  const result = await request<{
    status: "COMPLETED" | "UNCONFIRMED";
    receipt: Transaction | null;
  }>(`/accounts/${accountId}/movements/${id}`);
  if (result.status === "UNCONFIRMED") return null;
  if (
    result.status !== "COMPLETED" ||
    result.receipt?.type !== "TRANSFER_OUT" ||
    !result.receipt.pixKey
  ) {
    throw new ApiError(
      "server",
      "Não foi possível identificar o comprovante deste Pix.",
    );
  }
  // Só removemos a pendência após o servidor devolver o comprovante confirmado.
  try {
    const saved = pendingPixRecord(accountId, id);
    if (saved) clearMovement(saved.fingerprintKey, id);
    forgetPendingPix(accountId, id);
  } catch {
    /* o comprovante continua válido mesmo se não for possível atualizar o navegador */
  }
  return result.receipt;
}

// Login por sessão. Nenhuma senha ou token de sessão é guardado no navegador pelo app: o cookie é
// HttpOnly e a senha só vai no corpo do POST.

/** Sessão atual, para restaurar o app ao recarregar. Sem sessão, rejeita com 'unauthenticated'. */
export function currentUser(): Promise<SessionUser> {
  return request<SessionUser>("/auth/me");
}

export async function login(
  email: string,
  password: string,
): Promise<SessionUser> {
  const user = await post<SessionUser>("/auth/login", { email, password });
  // O servidor troca o ID da sessão e o token CSRF no login.
  forgetCsrf();
  return user;
}

/** Cria a conta de teste e o login juntos; a sessão já começa aberta. */
export async function register(data: Registration): Promise<SessionUser> {
  const user = await post<SessionUser>("/auth/register", data);
  forgetCsrf();
  return user;
}

/** A conta temporária é criada no servidor, sem senha ou credencial reutilizável. */
export async function startGuestSession(): Promise<SessionUser> {
  const user = await post<SessionUser>("/auth/guest", {});
  forgetCsrf();
  return user;
}

/** Encerra a sessão no servidor (invalida e apaga o cookie). */
export async function logout(): Promise<void> {
  try {
    await post<void>("/auth/logout");
  } finally {
    forgetCsrf();
  }
}

export function getBalance(accountId: string): Promise<number> {
  return request<number>(`/accounts/${accountId}`);
}

export function getStatement(accountId: string): Promise<Statement> {
  return request<Statement>(`/accounts/${accountId}/statement`);
}

/** The cursor is an existing transaction UUID, not an offset into the ledger. */
export function getStatementPage(
  accountId: string,
  options: StatementPageOptions = {},
): Promise<StatementPage> {
  const params = new URLSearchParams({ limit: String(options.limit ?? 50) });
  for (const key of ["before", "from", "until", "q"] as const) {
    const value = options[key];
    if (value) params.set(key, value);
  }
  return request<StatementPage>(
    `/accounts/${accountId}/statement/page?${params}`,
    { signal: options.signal },
  );
}

export interface ReserveBalance {
  availableCents: number;
  reservedCents: number;
}
export const getReserve = (accountId: string): Promise<ReserveBalance> =>
  request("/accounts/" + accountId + "/reserve");
export const saveReserve = (
  accountId: string,
  amountCents: number,
  token: string,
): Promise<Transaction> =>
  movementPost(
    "/accounts/" + accountId + "/reserve/saves",
    { amountCents },
    token,
  );
export const redeemReserve = (
  accountId: string,
  amountCents: number,
  token: string,
): Promise<Transaction> =>
  movementPost(
    "/accounts/" + accountId + "/reserve/redemptions",
    { amountCents },
    token,
  );

export function hasPendingReserve(accountId: string): boolean {
  try {
    return localStorage.getItem(reservePendingKey(accountId)) !== null;
  } catch {
    return false;
  }
}
export async function checkPendingReserve(
  accountId: string,
): Promise<Transaction | null> {
  const fingerprint = localStorage.getItem(reservePendingKey(accountId));
  if (!fingerprint) return null;
  const id = localStorage.getItem(fingerprint);
  if (!id) {
    // The completed request cleared its identifier before the app closed.
    localStorage.removeItem(reservePendingKey(accountId));
    return null;
  }
  const result = await request<{
    status: "COMPLETED" | "UNCONFIRMED";
    receipt: Transaction | null;
  }>("/accounts/" + accountId + "/movements/" + id);
  if (result.status === "UNCONFIRMED") return null;
  if (
    !result.receipt ||
    !["RESERVE_SAVE", "RESERVE_REDEEM"].includes(result.receipt.type)
  ) {
    throw new ApiError(
      "server",
      "Não foi possível identificar o comprovante da reserva.",
    );
  }
  clearMovement(fingerprint, id);
  if (localStorage.getItem(reservePendingKey(accountId)) === fingerprint)
    localStorage.removeItem(reservePendingKey(accountId));
  return result.receipt;
}

export function deposit(
  accountId: string,
  amountCents: number,
): Promise<Transaction> {
  return movementPost(`/accounts/${accountId}/deposits`, { amountCents });
}

// Saque e transferência por ID também exigem a autorização (rotas legadas, sem tela no app).
export function withdraw(
  accountId: string,
  amountCents: number,
  token: string,
): Promise<Transaction> {
  return movementPost(
    `/accounts/${accountId}/withdrawals`,
    { amountCents },
    token,
  );
}

export async function transfer(
  fromAccountId: string,
  toAccountId: string,
  amountCents: number,
  token: string,
): Promise<Transaction> {
  try {
    return await movementPost(
      "/transfers",
      { fromAccountId, toAccountId, amountCents },
      token,
    );
  } catch (e) {
    // O 404 vale para as duas contas; o detalhe traz o ID que faltou.
    if (
      e instanceof ApiError &&
      e.kind === "not_found" &&
      e.detail.includes(toAccountId.toLowerCase())
    ) {
      throw new ApiError(
        "recipient_not_found",
        "A conta de destino não existe. Confira o ID do destinatário.",
        false,
        e.detail,
      );
    }
    throw e;
  }
}

// Credit simulation: the API owns pricing, eligibility, invoice arithmetic and authorization.
export interface CreditProfile {
  score: number;
  riskTier: "LOW" | "MEDIUM" | "HIGH";
  simulatedIncomeCents: number;
  referenceBalanceCents: number;
  starterLimitCents: number;
  outstandingDebtCents: number;
  monthlyCommitmentCents: number;
  monthlyCapacityCents: number;
  installmentBudgetCents: number;
  loanRateBps: number;
  maximumLoan12MonthsCents: number;
  overdue: boolean;
  paidOnTime: number;
  paidLate: number;
}
export interface CreditCard {
  issued: boolean;
  holderName: string;
  totalLimitCents: number | null;
  availableLimitCents: number | null;
  usedLimitCents: number | null;
  maskedNumber: string | null;
  blocked: boolean;
  locked: boolean;
  closingDate: string;
  dueDate: string;
  currentInvoiceCents: number | null;
}
export interface CardAccessStatus {
  expiresAt: string | null;
  remainingSeconds: number;
}
export interface CardDetails {
  holderName: string;
  cardNumber: string;
  cvv: string;
  expiration: string;
  simulated: boolean;
  accessExpiresAt: string | null;
  accessRemainingSeconds: number;
}
export interface CreditCatalogItem {
  catalogId: string;
  itemName: string;
  merchant: string;
  category: string;
  story: string;
  amountCents: number;
  maxInstallments: number;
}
export interface CardPurchase {
  purchaseId: string;
  merchant: string;
  amountCents: number;
  installments: number;
  purchasedAt: string;
  catalogId?: string | null;
  itemName?: string | null;
}
export interface InvoicePurchase extends CardPurchase {
  installmentNumber: number;
  anticipatedCents?: number;
}
export interface CreditInvoice {
  month: string;
  closingDate: string;
  dueDate: string;
  totalCents: number;
  paidCents: number;
  remainingCents: number;
  status: "OPEN" | "CLOSED" | "PAID" | "OVERDUE";
  purchases: InvoicePurchase[];
  discountCents?: number;
}
export interface AnticipationOptions {
  availableInstallments: number;
  maxInstallments: number;
  discountRateBps: number;
}
export interface AnticipationLine {
  purchaseId: string;
  installmentNumber: number;
  installments: number;
  merchant: string;
  itemName?: string | null;
  month: string;
  nominalCents: number;
  discountCents: number;
  amountCents: number;
}
export interface AnticipationQuote {
  quoteId: string;
  installments: number;
  nominalCents: number;
  discountCents: number;
  amountCents: number;
  expiresAt: string;
  lines: AnticipationLine[];
  simulated: boolean;
}
export interface AnticipationPayment {
  quoteId: string;
  installments: number;
  nominalCents: number;
  discountCents: number;
  amountCents: number;
  transaction: Transaction;
}
export interface LoanQuote {
  quoteId: string;
  principalCents: number;
  months: number;
  rateBps: number;
  installmentCents: number;
  totalCents: number;
  totalInterestCents: number;
  expiresAt: string;
  simulated: boolean;
}
export interface LoanInstallment {
  number: number;
  dueDate: string;
  amountCents: number;
  status: "PENDING" | "OVERDUE" | "PAID";
  paidOn: string | null;
}
export interface CreditLoan {
  loanId: string;
  quoteId: string;
  principalCents: number;
  months: number;
  rateBps: number;
  installmentCents: number;
  totalCents: number;
  remainingCents: number;
  status: "ACTIVE" | "OVERDUE" | "PAID";
  contractedAt: string;
  installments: LoanInstallment[];
}
export interface InvoicePayment {
  month: string;
  amountCents: number;
  transaction: Transaction;
}
export interface LoanPayment {
  loanId: string;
  installment: number;
  amountCents: number;
  transaction: Transaction;
}
const creditPath = (accountId: string) => "/accounts/" + accountId + "/credit";
export const getCreditProfile = (accountId: string) =>
  request<CreditProfile>(creditPath(accountId));
export const getCreditCard = (accountId: string) =>
  request<CreditCard>(creditPath(accountId) + "/card");
export const getCardAccess = (accountId: string) =>
  request<CardAccessStatus>(creditPath(accountId) + "/card/access");
export const listCreditInvoices = (accountId: string) =>
  request<CreditInvoice[]>(creditPath(accountId) + "/card/invoices");
export const listCreditLoans = (accountId: string) =>
  request<CreditLoan[]>(creditPath(accountId) + "/loans");
export const issueCreditCard = (accountId: string, token: string) =>
  movementPost<CreditCard>(creditPath(accountId) + "/card", {}, token);
// Revealed card details must never be persisted or returned through the movement retry store.
export const revealCardDetails = (accountId: string, token?: string) =>
  post<CardDetails>(creditPath(accountId) + "/card/details", {}, token);
export const setCreditCardLock = (
  accountId: string,
  locked: boolean,
  token: string,
) =>
  movementPost<CreditCard>(
    creditPath(accountId) + "/card/lock",
    { locked },
    token,
  );
export const getRandomCreditPurchase = (accountId: string, exclude?: string) =>
  request<CreditCatalogItem>(
    creditPath(accountId) +
      "/card/catalog" +
      (exclude ? "?exclude=" + encodeURIComponent(exclude) : ""),
  );
export const makeCardPurchase = (
  accountId: string,
  amountCents: number,
  merchant: string,
  installments: number,
  token: string,
  catalogId?: string,
) =>
  movementPost<CardPurchase>(
    creditPath(accountId) + "/card/purchases",
    {
      amountCents,
      merchant,
      installments,
      ...(catalogId ? { catalogId } : {}),
    },
    token,
  );
export const payCreditInvoice = (
  accountId: string,
  month: string,
  amountCents: number,
  token: string,
) =>
  movementPost<InvoicePayment>(
    creditPath(accountId) + "/card/invoices/" + month + "/payments",
    { amountCents },
    token,
  );
export const getAnticipationOptions = (accountId: string) =>
  request<AnticipationOptions>(creditPath(accountId) + "/card/anticipation");
export const quoteAnticipation = (accountId: string, installments: number) =>
  movementPost<AnticipationQuote>(
    creditPath(accountId) + "/card/anticipation/quote",
    { installments },
  );
export const payAnticipation = (
  accountId: string,
  quoteId: string,
  amountCents: number,
  token: string,
) =>
  movementPost<AnticipationPayment>(
    creditPath(accountId) + "/card/anticipation/payments",
    { quoteId, amountCents },
    token,
  );
export const quoteLoan = (
  accountId: string,
  principalCents: number,
  months: number,
) =>
  movementPost<LoanQuote>(creditPath(accountId) + "/loans/quote", {
    principalCents,
    months,
  });
export const contractLoan = (
  accountId: string,
  quoteId: string,
  principalCents: number,
  token: string,
) =>
  movementPost<CreditLoan>(
    creditPath(accountId) + "/loans",
    { quoteId, principalCents },
    token,
  );
export const payLoanInstallment = (
  accountId: string,
  loanId: string,
  number: number,
  amountCents: number,
  token: string,
) =>
  movementPost<LoanPayment>(
    creditPath(accountId) +
      "/loans/" +
      loanId +
      "/installments/" +
      number +
      "/payments",
    { amountCents },
    token,
  );
