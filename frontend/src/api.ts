import { MAX_CENTS, formatBRL } from './money';

export type TransactionType = 'DEPOSIT' | 'WITHDRAWAL' | 'TRANSFER_OUT' | 'TRANSFER_IN';

export interface Transaction {
  transactionId: string;
  type: TransactionType;
  amountCents: number;
  balanceAfterCents: number;
  counterpartyAccountId: string | null;
  timestamp: string;
}

export interface Statement {
  accountId: string;
  balanceCents: number;
  transactions: Transaction[];
}

export type ErrorKind =
  | 'network'
  | 'not_found'
  | 'recipient_not_found'
  | 'insufficient_funds'
  | 'self_transfer'
  | 'limit'
  | 'invalid'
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
