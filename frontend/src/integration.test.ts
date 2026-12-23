import { beforeAll, describe, expect, it, vi } from 'vitest';
import { ApiError, createAccount, deposit, getBalance, getStatement, transfer, withdraw } from './api';
import { parseBRL } from './money';

// Roda só com `npm run test:integration`, com a API (8080) e o Vite (5173) no ar.
// Usa o cliente real do app e passa pelo proxy /api, como o navegador.
const enabled = process.env.npm_lifecycle_event === 'test:integration';
const origin = process.env.NIMBO_WEB ?? 'http://127.0.0.1:5173';

describe.runIf(enabled)('fluxo real via proxy do Vite', () => {
  beforeAll(() => {
    const realFetch = globalThis.fetch;
    vi.stubGlobal('fetch', (input: string, init?: RequestInit) => realFetch(origin + input, init));
  });

  async function rejected(promise: Promise<unknown>): Promise<ApiError> {
    const error = await promise.catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    return error as ApiError;
  }

  it('abre contas, movimenta e confere extrato e saldos', async () => {
    const me = await createAccount();
    const friend = await createAccount();

    const d = await deposit(me, parseBRL('150,29')!);
    expect(d.balanceAfterCents).toBe(15029);

    const w = await withdraw(me, parseBRL('0,29')!);
    expect(w.balanceAfterCents).toBe(15000);

    const t = await transfer(me, friend, parseBRL('100,00')!);
    expect(t).toMatchObject({ type: 'TRANSFER_OUT', amountCents: 10000, balanceAfterCents: 5000 });
    expect(t.counterpartyAccountId).toBe(friend);

    const mine = await getStatement(me);
    expect(mine.balanceCents).toBe(5000);
    expect(mine.transactions.map((x) => x.type)).toEqual(['DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT']);

    expect(await getBalance(friend)).toBe(10000);
    const theirs = await getStatement(friend);
    expect(theirs.transactions[0]).toMatchObject({ type: 'TRANSFER_IN', transactionId: t.transactionId });
  });

  it('traduz as recusas da API', async () => {
    const me = await createAccount();
    const other = await createAccount();
    const ghost = '00000000-0000-4000-8000-000000000000';

    expect((await rejected(withdraw(me, 1))).kind).toBe('insufficient_funds');
    expect((await rejected(transfer(me, other, 1))).kind).toBe('insufficient_funds');
    expect((await rejected(transfer(me, me, 1))).kind).toBe('self_transfer');
    expect((await rejected(transfer(me, ghost, 1))).kind).toBe('recipient_not_found');
    expect((await rejected(getStatement(ghost))).kind).toBe('not_found');
    expect((await rejected(getBalance(ghost))).kind).toBe('not_found');
    expect((await rejected(deposit(me, 0))).kind).toBe('invalid');

    await deposit(me, 2_147_483_647);
    expect((await rejected(deposit(me, 1))).kind).toBe('limit');

    // Nenhuma recusa altera o extrato.
    expect((await getStatement(me)).transactions).toHaveLength(1);
  });
});
