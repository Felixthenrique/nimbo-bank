import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, createAccount, deposit, getBalance, getStatement, isUuid, transfer, withdraw } from './api';

const A = '11111111-1111-4111-8111-111111111111';
const B = '22222222-2222-4222-8222-222222222222';

function reply(status: number, body?: unknown) {
  const fetchMock = vi.fn().mockImplementation(
    async () =>
      new Response(body === undefined ? null : JSON.stringify(body), {
        status,
        headers: { 'Content-Type': 'application/json' },
      }),
  );
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

function problem(status: number, code: string, detail = '') {
  return reply(status, { status, code, detail });
}

async function failure(promise: Promise<unknown>): Promise<ApiError> {
  const error = await promise.then(
    () => {
      throw new Error('a chamada deveria falhar');
    },
    (e: unknown) => e,
  );
  expect(error).toBeInstanceOf(ApiError);
  return error as ApiError;
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('requisições', () => {
  it('cria conta com POST /api/accounts', async () => {
    const fetchMock = reply(200, A);
    await expect(createAccount()).resolves.toBe(A);
    expect(fetchMock).toHaveBeenCalledWith('/api/accounts', expect.objectContaining({ method: 'POST' }));
  });

  it('envia depósito e saque em centavos inteiros', async () => {
    const fetchMock = reply(200, {});
    await deposit(A, 1050);
    await withdraw(A, 25);
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/deposits`);
    expect(fetchMock.mock.calls[0][1].body).toBe('{"amountCents":1050}');
    expect(fetchMock.mock.calls[0][1].headers).toEqual({ 'Content-Type': 'application/json' });
    expect(fetchMock.mock.calls[1][0]).toBe(`/api/accounts/${A}/withdrawals`);
    expect(fetchMock.mock.calls[1][1].body).toBe('{"amountCents":25}');
  });

  it('envia transferência com origem, destino e valor', async () => {
    const fetchMock = reply(200, {});
    await transfer(A, B, 3000);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/transfers');
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      fromAccountId: A,
      toAccountId: B,
      amountCents: 3000,
    });
  });

  it('lê o extrato', async () => {
    const statement = { accountId: A, balanceCents: 500, transactions: [] };
    reply(200, statement);
    await expect(getStatement(A)).resolves.toEqual(statement);
  });
});

describe('erros', () => {
  it('saldo insuficiente', async () => {
    problem(422, 'INSUFFICIENT_FUNDS');
    const e = await failure(withdraw(A, 999));
    expect(e.kind).toBe('insufficient_funds');
    expect(e.message).toBe('Saldo insuficiente para esta operação.');
    expect(e.uncertain).toBe(false);
  });

  it('transferência para a própria conta', async () => {
    problem(422, 'SELF_TRANSFER');
    expect((await failure(transfer(A, A, 1))).kind).toBe('self_transfer');
  });

  it('limite de saldo', async () => {
    problem(422, 'BALANCE_LIMIT_EXCEEDED');
    expect((await failure(deposit(A, 1))).message).toContain('R$ 21.474.836,47');
  });

  it('distingue destinatário inexistente', async () => {
    problem(404, 'ACCOUNT_NOT_FOUND', `Account ${B} was not found.`);
    const e = await failure(transfer(A, B.toUpperCase(), 1));
    expect(e.kind).toBe('recipient_not_found');
    expect(e.message).toContain('conta de destino');
  });

  it('origem inexistente na transferência', async () => {
    problem(404, 'ACCOUNT_NOT_FOUND', `Account ${A} was not found.`);
    const e = await failure(transfer(A, B, 1));
    expect(e.kind).toBe('not_found');
  });

  it('404 sem corpo no saldo', async () => {
    reply(404);
    expect((await failure(getBalance(A))).kind).toBe('not_found');
  });

  it('valor recusado pela API', async () => {
    problem(400, 'INVALID_AMOUNT');
    expect((await failure(deposit(A, 0))).kind).toBe('invalid');
  });

  it('falha de rede numa operação fica marcada como incerta', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
    const e = await failure(deposit(A, 100));
    expect(e.kind).toBe('network');
    expect(e.uncertain).toBe(true);
  });

  it('falha de rede numa consulta não é incerta', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
    const e = await failure(getStatement(A));
    expect(e.kind).toBe('network');
    expect(e.uncertain).toBe(false);
  });

  it('erro do proxy com a API fora do ar', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 500 })));
    const e = await failure(transfer(A, B, 100));
    expect(e.kind).toBe('server');
    expect(e.uncertain).toBe(true);
  });
});

describe('isUuid', () => {
  it('aceita UUIDs com espaços nas pontas e maiúsculas', () => {
    expect(isUuid(A)).toBe(true);
    expect(isUuid(` ${B.toUpperCase()} `)).toBe(true);
  });

  it.each(['', 'abc', A.slice(0, -1), `${A}0`, A.replaceAll('-', '')])('recusa "%s"', (value) => {
    expect(isUuid(value)).toBe(false);
  });
});
