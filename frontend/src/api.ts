import { MAX_CENTS, formatBRL } from './money';
import type { PixKeyType } from './pix';

export type TransactionType = 'DEPOSIT' | 'WITHDRAWAL' | 'TRANSFER_OUT' | 'TRANSFER_IN';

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

export type ErrorKind =
  | 'network'
  | 'not_found'
  | 'recipient_not_found'
  | 'insufficient_funds'
  | 'self_transfer'
  | 'limit'
  | 'invalid'
  | 'pix_key_not_found'
  | 'pix_key_changed'
  | 'pix_key_invalid'
  | 'pix_key_ambiguous'
  | 'pix_key_taken'
  | 'pix_key_limit'
  | 'server';

export class ApiError extends Error {
  constructor(
    readonly kind: ErrorKind,
    message: string,
    // true quando não dá para saber se o servidor executou a operação.
    readonly uncertain = false,
    readonly detail = '',
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

// Todas as chamadas passam pelo proxy do Vite (/api -> localhost:8080).
const BASE = '/api';
const TIMEOUT_MS = 15_000;

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isUuid(value: string): boolean {
  return UUID_RE.test(value.trim());
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const mutation = (init.method ?? 'GET') !== 'GET';
  let res: Response;
  try {
    res = await fetch(BASE + path, {
      ...init,
      headers: init.body ? { 'Content-Type': 'application/json' } : undefined,
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
  } catch {
    // A API não tem chave de idempotência: depois de uma falha de rede numa
    // operação, o certo é conferir o extrato em vez de reenviar às cegas.
    throw new ApiError(
      'network',
      'Sem resposta do servidor. Verifique sua conexão e se a API está rodando.',
      mutation,
    );
  }

  if (res.status === 204) return undefined as T;
  if (res.ok) return (await res.json()) as T;

  const body = await res.json().catch(() => null);
  throw toApiError(res.status, body, mutation);
}

function toApiError(status: number, body: unknown, mutation: boolean): ApiError {
  const code = typeof body === 'object' && body && 'code' in body ? String(body.code) : '';
  const detail = typeof body === 'object' && body && 'detail' in body ? String(body.detail) : '';

  switch (code) {
    case 'INSUFFICIENT_FUNDS':
      return new ApiError('insufficient_funds', 'Saldo insuficiente para esta operação.', false, detail);
    case 'SELF_TRANSFER':
      return new ApiError('self_transfer', 'Não é possível transferir para a própria conta.', false, detail);
    case 'BALANCE_LIMIT_EXCEEDED':
      return new ApiError(
        'limit',
        `A operação passaria do saldo máximo permitido (${formatBRL(MAX_CENTS)}).`,
        false,
        detail,
      );
    case 'PIX_KEY_NOT_FOUND':
      return new ApiError('pix_key_not_found', 'Nenhuma conta usa essa chave Pix neste simulador.', false, detail);
    // Nos dois casos nada foi debitado; a saída é consultar o destinatário de novo.
    case 'PIX_KEY_CHANGED':
      return new ApiError(
        'pix_key_changed',
        'Essa chave Pix foi removida ou recadastrada depois da consulta. Nada foi enviado. Busque o destinatário de novo.',
        false,
        detail,
      );
    case 'PIX_KEY_ID_REQUIRED':
      return new ApiError(
        'pix_key_changed',
        'Faltou a consulta do destinatário. Nada foi enviado. Busque o destinatário de novo.',
        false,
        detail,
      );
    case 'INVALID_PIX_KEY':
      return new ApiError('pix_key_invalid', 'Chave Pix inválida. Confira o formato.', false, detail);
    case 'AMBIGUOUS_PIX_KEY':
      return new ApiError(
        'pix_key_ambiguous',
        'Esses 11 dígitos podem ser um CPF ou um celular. Escolha o tipo da chave.',
        false,
        detail,
      );
    case 'PIX_KEY_ALREADY_REGISTERED':
      return new ApiError('pix_key_taken', 'Essa chave já está cadastrada no simulador.', false, detail);
    case 'PIX_KEY_LIMIT_REACHED':
      return new ApiError('pix_key_limit', 'Cada conta pode ter no máximo 5 chaves Pix.', false, detail);
    case 'INVALID_DESCRIPTION':
      return new ApiError('invalid', 'A descrição precisa ter até 140 caracteres, sem quebras de linha.', false, detail);
  }
  if (status === 404) {
    return new ApiError('not_found', 'Conta não encontrada.', false, detail);
  }
  if (status >= 400 && status < 500) {
    return new ApiError('invalid', 'Os dados enviados foram recusados. Revise e tente de novo.', false, detail);
  }
  // Um 5xx vindo do proxy costuma significar que a API está fora do ar.
  return new ApiError(
    'server',
    'O servidor não conseguiu responder. Verifique se a API está rodando e tente de novo.',
    mutation,
    detail,
  );
}

export function listPixKeys(accountId: string): Promise<PixKey[]> {
  return request<PixKey[]>(`/accounts/${accountId}/pix-keys`);
}

/** Cadastra a chave. O tipo só é obrigatório quando a entrada é ambígua (CPF ou celular). */
export function registerPixKey(accountId: string, key: string, type?: PixKeyType): Promise<PixKey> {
  return post<PixKey>(`/accounts/${accountId}/pix-keys`, { key, type });
}

/** A chave aleatória é gerada pelo servidor. */
export function createRandomPixKey(accountId: string): Promise<PixKey> {
  return post<PixKey>(`/accounts/${accountId}/pix-keys/random`);
}

export function removePixKey(accountId: string, keyId: string): Promise<void> {
  return request<void>(`/accounts/${accountId}/pix-keys/${keyId}`, { method: 'DELETE' });
}

export function lookupPixRecipient(accountId: string, key: string, type?: PixKeyType): Promise<PixRecipient> {
  const params = new URLSearchParams({ key });
  if (type) params.set('type', type);
  return request<PixRecipient>(`/accounts/${accountId}/pix/recipient?${params}`);
}

/** Envia o Pix para o registro consultado; o keyId vem de lookupPixRecipient. */
export function sendPix(
  accountId: string,
  pix: { key: string; keyType?: PixKeyType; keyId: string; amountCents: number; description?: string },
): Promise<Transaction> {
  return post<Transaction>(`/accounts/${accountId}/pix/transfers`, pix);
}

export function createDemoRecipient(): Promise<DemoRecipient> {
  return post<DemoRecipient>('/pix/demo-recipients');
}

function post<T>(path: string, body?: unknown): Promise<T> {
  return request<T>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) });
}

export function createAccount(): Promise<string> {
  return post<string>('/accounts');
}

export function getBalance(accountId: string): Promise<number> {
  return request<number>(`/accounts/${accountId}`);
}

export function getStatement(accountId: string): Promise<Statement> {
  return request<Statement>(`/accounts/${accountId}/statement`);
}

export function deposit(accountId: string, amountCents: number): Promise<Transaction> {
  return post<Transaction>(`/accounts/${accountId}/deposits`, { amountCents });
}

export function withdraw(accountId: string, amountCents: number): Promise<Transaction> {
  return post<Transaction>(`/accounts/${accountId}/withdrawals`, { amountCents });
}

export async function transfer(fromAccountId: string, toAccountId: string, amountCents: number): Promise<Transaction> {
  try {
    return await post<Transaction>('/transfers', { fromAccountId, toAccountId, amountCents });
  } catch (e) {
    // O 404 vale para as duas contas; o detalhe traz o ID que faltou.
    if (e instanceof ApiError && e.kind === 'not_found' && e.detail.includes(toAccountId.toLowerCase())) {
      throw new ApiError('recipient_not_found', 'A conta de destino não existe. Confira o ID do destinatário.', false, e.detail);
    }
    throw e;
  }
}
