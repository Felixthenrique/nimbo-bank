import { beforeAll, describe, expect, it, vi } from 'vitest';
import {
  ApiError,
  createAccount,
  createDemoRecipient,
  createRandomPixKey,
  deposit,
  getBalance,
  getStatement,
  listPixKeys,
  lookupPixRecipient,
  registerPixKey,
  removePixKey,
  sendPix,
  transfer,
  withdraw,
} from './api';
import { filterTransactions, normalizeText, toDateInput } from './history';
import { parseBRL } from './money';
import { parsePixKey } from './pix';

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

  it('Pix simulado: chaves, consulta, envio e extrato dos dois lados', async () => {
    const me = await createAccount();
    const tag = crypto.randomUUID().slice(0, 8);
    await deposit(me, parseBRL('200,00')!);

    // Minhas chaves: e-mail detectado e normalizado, aleatória gerada no servidor, duplicata recusada.
    const email = parsePixKey(`  Eu.${tag}@NIMBO.test `);
    expect(email).toMatchObject({ ok: true, type: 'EMAIL', value: `eu.${tag}@nimbo.test` });
    const own = await registerPixKey(me, `eu.${tag}@nimbo.test`);
    const random = await createRandomPixKey(me);
    expect(random.type).toBe('RANDOM');
    expect((await listPixKeys(me)).map((k) => k.type)).toEqual(['EMAIL', 'RANDOM']);

    const demo = await createDemoRecipient();
    const demoEmail = demo.keys.find((k) => k.type === 'EMAIL')!;
    expect((await rejected(registerPixKey(me, demoEmail.value.toUpperCase()))).kind).toBe('pix_key_taken');

    // Consulta mostra nome, chave e o keyId do registro; a própria chave e chaves inexistentes são recusadas.
    const recipient = await lookupPixRecipient(me, demoEmail.value);
    expect(recipient).toEqual({
      keyId: demoEmail.keyId,
      holderName: demo.holderName,
      keyType: 'EMAIL',
      key: demoEmail.value,
    });
    expect((await rejected(lookupPixRecipient(me, own.value))).kind).toBe('self_transfer');
    expect((await rejected(lookupPixRecipient(me, `ninguem.${tag}@nimbo.test`))).kind).toBe('pix_key_not_found');
    expect((await rejected(lookupPixRecipient(me, '11900000083'))).kind).toBe('pix_key_ambiguous');

    const tx = await sendPix(me, {
      key: recipient.key,
      keyType: recipient.keyType,
      keyId: recipient.keyId,
      amountCents: parseBRL('12,50')!,
      description: 'Almoço de sexta',
    });
    expect(tx).toMatchObject({ type: 'TRANSFER_OUT', balanceAfterCents: 18750, counterpartyName: demo.holderName });
    const { key, keyId } = recipient;
    expect((await rejected(sendPix(me, { key, keyId, amountCents: 999_999 }))).kind).toBe('insufficient_funds');
    expect((await rejected(sendPix(me, { key, keyId, amountCents: 0 }))).kind).toBe('invalid');

    // O extrato real alimenta a busca: nome sem acento e descrição em maiúsculas.
    const mine = await getStatement(me);
    expect(mine.balanceCents).toBe(18750);
    const today = toDateInput(new Date());
    const firstName = normalizeText(demo.holderName.split(' ')[0]);
    expect(filterTransactions(mine.transactions, { start: today, end: today, query: firstName })).toHaveLength(1);
    expect(filterTransactions(mine.transactions, { start: today, end: today, query: 'ALMOCO' })).toHaveLength(1);

    // O ID da conta de quem recebe não aparece na resposta do Pix.
    expect(tx.counterpartyAccountId).toBeNull();

    // Outra conta nossa, com celular fictício, recebe e devolve pela minha chave aleatória.
    const friend = await createAccount();
    const phone = await registerPixKey(friend, `+55 11 9${String(Date.now()).slice(-8)}`);
    expect(phone.value).toMatch(/^\+55119\d{8}$/);
    const friendRecipient = await lookupPixRecipient(me, phone.value);
    expect(friendRecipient.keyId).toBe(phone.keyId);
    await sendPix(me, { key: phone.value, keyId: phone.keyId, amountCents: 1000, description: 'Presente' });
    const theirs = await getStatement(friend);
    expect(theirs.transactions[0]).toMatchObject({
      type: 'TRANSFER_IN',
      counterpartyName: mine.holderName,
      counterpartyAccountId: null,
      description: 'Presente',
      pixKeyType: 'PHONE',
    });
    const back = await sendPix(friend, { key: random.value.toUpperCase(), keyId: random.keyId, amountCents: 250 });
    expect(back.counterpartyName).toBe(mine.holderName);
    expect(await getBalance(me)).toBe(18000);

    // Chave removida deixa de receber, mesmo com o keyId da consulta anterior.
    await removePixKey(me, random.keyId);
    expect((await rejected(sendPix(friend, { key: random.value, keyId: random.keyId, amountCents: 1 }))).kind).toBe(
      'pix_key_changed',
    );
    expect((await rejected(lookupPixRecipient(friend, random.value))).kind).toBe('pix_key_not_found');
  });

  it('Pix: chave recadastrada depois da consulta exige nova consulta', async () => {
    const me = await createAccount();
    const first = await createAccount();
    const second = await createAccount();
    await deposit(me, 1000);
    const email = `troca.${crypto.randomUUID().slice(0, 8)}@nimbo.test`;
    const original = await registerPixKey(first, email);
    const looked = await lookupPixRecipient(me, email);
    const firstName = (await getStatement(first)).holderName;
    expect(looked).toMatchObject({ keyId: original.keyId, holderName: firstName });

    // Recadastro pela mesma conta: outro keyId, a confirmação antiga é recusada.
    await removePixKey(first, original.keyId);
    const again = await registerPixKey(first, email);
    expect(again.keyId).not.toBe(original.keyId);
    expect((await rejected(sendPix(me, { key: email, keyId: looked.keyId, amountCents: 100 }))).kind).toBe(
      'pix_key_changed',
    );

    // Recadastro por outra conta: a confirmação antiga também não leva dinheiro ao novo titular.
    await removePixKey(first, again.keyId);
    await registerPixKey(second, email);
    expect((await rejected(sendPix(me, { key: email, keyId: looked.keyId, amountCents: 100 }))).kind).toBe(
      'pix_key_changed',
    );
    expect(await getBalance(me)).toBe(1000);
    expect(await getBalance(first)).toBe(0);
    expect(await getBalance(second)).toBe(0);
    expect((await getStatement(me)).transactions).toHaveLength(1);

    // Sem keyId não há envio.
    const missing = { key: email, amountCents: 100 } as unknown as Parameters<typeof sendPix>[1];
    expect((await rejected(sendPix(me, missing))).kind).toBe('pix_key_changed');

    // Nova consulta mostra o titular atual e libera o envio para ele.
    const fresh = await lookupPixRecipient(me, email);
    expect(fresh.holderName).toBe((await getStatement(second)).holderName);
    await sendPix(me, { key: email, keyId: fresh.keyId, amountCents: 100 });
    expect(await getBalance(second)).toBe(100);
    expect(await getBalance(first)).toBe(0);
  });
});
