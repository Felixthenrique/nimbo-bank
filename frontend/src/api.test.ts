import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  ApiError,
  authorizeWithPin,
  changePin,
  createAccount,
  createPin,
  createDemoRecipient,
  createRandomPixKey,
  deposit,
  getBalance,
  getStatement,
  isUuid,
  listPixKeys,
  lookupPixRecipient,
  registerPixKey,
  removePixKey,
  sendPix,
  transfer,
  withdraw,
} from './api';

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
    await withdraw(A, 25, 'tok-saque');
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/deposits`);
    expect(fetchMock.mock.calls[0][1].body).toBe('{"amountCents":1050}');
    // Crédito de teste não leva token de autorização.
    expect(fetchMock.mock.calls[0][1].headers).toEqual({ 'Content-Type': 'application/json' });
    expect(fetchMock.mock.calls[1][0]).toBe(`/api/accounts/${A}/withdrawals`);
    expect(fetchMock.mock.calls[1][1].body).toBe('{"amountCents":25}');
    expect(fetchMock.mock.calls[1][1].headers).toEqual({
      'Content-Type': 'application/json',
      'X-Nimbo-Authorization': 'tok-saque',
    });
  });

  it('envia transferência com origem, destino e valor', async () => {
    const fetchMock = reply(200, {});
    await transfer(A, B, 3000, 'tok');
    expect(fetchMock.mock.calls[0][1].headers['X-Nimbo-Authorization']).toBe('tok');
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
    const e = await failure(withdraw(A, 999, 'tok'));
    expect(e.kind).toBe('insufficient_funds');
    expect(e.message).toBe('Saldo insuficiente para esta operação.');
    expect(e.uncertain).toBe(false);
  });

  it('transferência para a própria conta', async () => {
    problem(422, 'SELF_TRANSFER');
    expect((await failure(transfer(A, A, 1, 'tok'))).kind).toBe('self_transfer');
  });

  it('limite de saldo', async () => {
    problem(422, 'BALANCE_LIMIT_EXCEEDED');
    expect((await failure(deposit(A, 1))).message).toContain('R$ 21.474.836,47');
  });

  it('distingue destinatário inexistente', async () => {
    problem(404, 'ACCOUNT_NOT_FOUND', `Account ${B} was not found.`);
    const e = await failure(transfer(A, B.toUpperCase(), 1, 'tok'));
    expect(e.kind).toBe('recipient_not_found');
    expect(e.message).toContain('conta de destino');
  });

  it('origem inexistente na transferência', async () => {
    problem(404, 'ACCOUNT_NOT_FOUND', `Account ${A} was not found.`);
    const e = await failure(transfer(A, B, 1, 'tok'));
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
    const e = await failure(transfer(A, B, 100, 'tok'));
    expect(e.kind).toBe('server');
    expect(e.uncertain).toBe(true);
  });
});

describe('Pix simulado', () => {
  it('cadastra, lista, gera e remove chaves', async () => {
    const fetchMock = reply(201, {});
    await registerPixKey(A, '11900000083', 'CPF');
    await registerPixKey(A, 'ana@nimbo.test');
    await createRandomPixKey(A);
    await listPixKeys(A);
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/pix-keys`);
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ key: '11900000083', type: 'CPF' });
    expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({ key: 'ana@nimbo.test' });
    expect(fetchMock.mock.calls[2][0]).toBe(`/api/accounts/${A}/pix-keys/random`);
    expect(fetchMock.mock.calls[2][1].method).toBe('POST');
    expect(fetchMock.mock.calls[3][1].method).toBeUndefined();
  });

  it('remoção com 204 sem corpo', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetchMock);
    await expect(removePixKey(A, B)).resolves.toBeUndefined();
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/pix-keys/${B}`);
    expect(fetchMock.mock.calls[0][1].method).toBe('DELETE');
  });

  it('consulta o destinatário codificando a chave na URL e recebe o keyId', async () => {
    const fetchMock = reply(200, { keyId: B, holderName: 'Lia Cirro', keyType: 'PHONE', key: '+5511987654321' });
    const recipient = await lookupPixRecipient(A, '+5511987654321', 'PHONE');
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/pix/recipient?key=%2B5511987654321&type=PHONE`);
    expect(recipient.keyId).toBe(B);
  });

  it('envia Pix com chave, keyId consultado, valor e descrição', async () => {
    const fetchMock = reply(200, {});
    await sendPix(A, { key: 'ana@nimbo.test', keyType: 'EMAIL', keyId: B, amountCents: 1050, description: 'Almoço' }, 'tok-pix');
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/pix/transfers`);
    // O token vai só no header: nunca na URL nem no corpo.
    expect(fetchMock.mock.calls[0][1].headers['X-Nimbo-Authorization']).toBe('tok-pix');
    expect(fetchMock.mock.calls[0][0]).not.toContain('tok-pix');
    expect(fetchMock.mock.calls[0][1].body).not.toContain('tok-pix');
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      key: 'ana@nimbo.test',
      keyType: 'EMAIL',
      keyId: B,
      amountCents: 1050,
      description: 'Almoço',
    });
  });

  it('cria destinatário de exemplo', async () => {
    const fetchMock = reply(201, { holderName: 'Nina Brisa', keys: [] });
    await expect(createDemoRecipient()).resolves.toEqual({ holderName: 'Nina Brisa', keys: [] });
    expect(fetchMock.mock.calls[0][0]).toBe('/api/pix/demo-recipients');
  });

  it.each([
    [404, 'PIX_KEY_NOT_FOUND', 'pix_key_not_found'],
    [409, 'PIX_KEY_CHANGED', 'pix_key_changed'],
    [400, 'PIX_KEY_ID_REQUIRED', 'pix_key_changed'],
    [400, 'INVALID_PIX_KEY', 'pix_key_invalid'],
    [400, 'AMBIGUOUS_PIX_KEY', 'pix_key_ambiguous'],
    [409, 'PIX_KEY_ALREADY_REGISTERED', 'pix_key_taken'],
    [422, 'PIX_KEY_LIMIT_REACHED', 'pix_key_limit'],
    [400, 'INVALID_DESCRIPTION', 'invalid'],
  ])('%i %s → %s', async (status, code, kind) => {
    problem(status, code);
    const e = await failure(sendPix(A, { key: 'x@nimbo.test', keyId: B, amountCents: 1 }, 'tok'));
    expect(e.kind).toBe(kind);
    expect(e.uncertain).toBe(false);
  });
});

describe('segurança', () => {
  it('pede autorização com o PIN no corpo, nunca na URL', async () => {
    const fetchMock = reply(201, { token: 't', expiresAt: '', method: 'PIN' });
    const operation = { type: 'WITHDRAWAL' as const, amountCents: 100 };
    await authorizeWithPin(A, '246810', operation);
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/security/authorizations`);
    expect(fetchMock.mock.calls[0][0]).not.toContain('246810');
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ pin: '246810', operation });
  });

  it.each([
    [403, { code: 'PIN_INCORRECT', remainingAttempts: 3 }, 'pin_incorrect', 'PIN incorreto. Restam 3 tentativas.'],
    [403, { code: 'PIN_INCORRECT', remainingAttempts: 1 }, 'pin_incorrect', 'PIN incorreto. Resta 1 tentativa.'],
    [429, { code: 'PIN_LOCKED', retryAfterSeconds: 300 }, 'pin_locked', 'Muitas tentativas erradas. Por segurança, a confirmação está bloqueada por cerca de 5 min.'],
    [409, { code: 'PIN_NOT_CONFIGURED' }, 'pin_not_configured', 'Cadastre o PIN de movimentação antes de confirmar.'],
    [400, { code: 'WEAK_PIN' }, 'pin_invalid', 'Evite dígitos repetidos, sequências e padrões como 111111, 123456, 121212, 123123 e 112233.'],
    [403, { code: 'AUTHORIZATION_EXPIRED' }, 'authorization', 'A confirmação expirou. Nada foi enviado. Confirme de novo.'],
    [403, { code: 'AUTHORIZATION_ALREADY_USED' }, 'authorization', 'Essa confirmação já foi usada. Nada foi enviado de novo.'],
    [403, { code: 'AUTHORIZATION_MISMATCH' }, 'authorization', 'A confirmação não vale para esta operação. Nada foi enviado. Confirme de novo.'],
    [401, { code: 'AUTHORIZATION_REQUIRED' }, 'authorization', 'A confirmação não vale para esta operação. Nada foi enviado. Confirme de novo.'],
    [403, { code: 'WEBAUTHN_FAILED' }, 'device_failed', 'Não foi possível confirmar com o aparelho. Use o PIN.'],
  ])('%i %o → %s', async (status, body, kind, message) => {
    reply(status, { status, detail: '', ...body });
    const e = await failure(authorizeWithPin(A, '246810', { type: 'WITHDRAWAL', amountCents: 1 }));
    expect(e.kind).toBe(kind);
    expect(e.message).toBe(message);
    expect(e.uncertain).toBe(false);
  });

  it('cadastra e troca o PIN', async () => {
    const fetchMock = reply(201, {});
    await createPin(A, '246810', '246810');
    await changePin(A, '246810', '135792', '135792');
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/security/pin`);
    expect(fetchMock.mock.calls[1][1].method).toBe('PUT');
    expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({
      currentPin: '246810',
      newPin: '135792',
      newPinConfirmation: '135792',
    });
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
