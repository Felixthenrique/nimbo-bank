import { beforeAll, describe, expect, it, vi } from "vitest";
import {
  ApiError,
  createDemoRecipient,
  currentUser,
  forgetCsrf,
  logout,
  register,
  createRandomPixKey,
  deposit,
  getBalance,
  getStatement,
  getStatementPage,
  checkPendingPix,
  listPixKeys,
  lookupPixRecipient,
  registerPixKey,
  removePixKey,
  authorizeWithPin,
  authorizeRecentPurchase,
  createPin,
  getSecurity,
  sendPix as rawSendPix,
  transfer as rawTransfer,
  withdraw as rawWithdraw,
  type MovementOperation,
  getCreditProfile,
  getCreditCard,
  getCardAccess,
  issueCreditCard,
  revealCardDetails,
  makeCardPurchase,
  getRandomCreditPurchase,
  listCreditInvoices,
  payCreditInvoice,
  setCreditCardLock,
  quoteLoan,
  contractLoan,
  getAnticipationOptions,
  quoteAnticipation,
  payAnticipation,
  listCreditLoans,
  payLoanInstallment,
  getReserve,
  saveReserve,
  redeemReserve,
} from "./api";

// PIN fictício usado só nesta integração, nunca uma senha real.
const TEST_PIN = "246810";

// Como o app: cadastra o PIN de teste (uma vez), pede a autorização para o conteúdo exato e envia.
async function tokenFor(
  account: string,
  operation: MovementOperation,
): Promise<string> {
  if (!(await getSecurity(account)).pinConfigured)
    await createPin(account, TEST_PIN, TEST_PIN);
  return (await authorizeWithPin(account, TEST_PIN, operation)).token;
}

async function sendPix(account: string, pix: Parameters<typeof rawSendPix>[1]) {
  return rawSendPix(
    account,
    pix,
    await tokenFor(account, { type: "PIX", ...pix }),
  );
}

async function withdraw(account: string, amountCents: number) {
  return rawWithdraw(
    account,
    amountCents,
    await tokenFor(account, { type: "WITHDRAWAL", amountCents }),
  );
}

async function transfer(from: string, to: string, amountCents: number) {
  return rawTransfer(
    from,
    to,
    amountCents,
    await tokenFor(from, { type: "TRANSFER", toAccountId: to, amountCents }),
  );
}
import QRCode from "qrcode";
import { filterTransactions, normalizeText, toDateInput } from "./history";
import { parseBRL } from "./money";
import { parsePixKey } from "./pix";
import { encodePixCode, parsePixCode } from "./pixCode";
import { decodeQrPixels } from "./qrImage";
import { receiveKey } from "./screens/PixReceive";

/** Desenha o QR em pixels RGBA, com margem, para ler de volta com o jsQR. */
function qrPixels(text: string, scale = 4, margin = 4) {
  const { modules } = QRCode.create(text, { errorCorrectionLevel: "M" });
  const side = (modules.size + margin * 2) * scale;
  const data = new Uint8ClampedArray(side * side * 4).fill(255);
  for (let y = 0; y < side; y++) {
    for (let x = 0; x < side; x++) {
      const row = Math.floor(y / scale) - margin;
      const col = Math.floor(x / scale) - margin;
      if (
        row < 0 ||
        col < 0 ||
        row >= modules.size ||
        col >= modules.size ||
        !modules.get(row, col)
      )
        continue;
      data.fill(0, (y * side + x) * 4, (y * side + x) * 4 + 3);
    }
  }
  return { data, side };
}

// Roda só com `npm run test:integration`, com a API e o Vite no ar (NIMBO_WEB aponta o Vite).
// Usa o cliente real do app e passa pelo proxy /api, como o navegador.
const enabled = process.env.npm_lifecycle_event === "test:integration";
const origin = process.env.NIMBO_WEB ?? "http://127.0.0.1:5173";

// Senha fictícia só para estas contas de teste.
const TEST_PASSWORD = "NuvemTeste42!";
const NAMES = [
  "Lia Cirro",
  "Tom Garoa",
  "Nina Brisa",
  "Caio Neblina",
  "Iara Orvalho",
];

// No Node não há navegador guardando cookies. Cada usuário fictício ganha um "navegador" (Jar) com o
// próprio cookie de sessão e o próprio token CSRF. A chamada vai no navegador do dono da conta que
// aparece no caminho (ou do fromAccountId em /transfers); o resto usa o navegador ativo.
interface Jar {
  cookie: string | null;
  csrf: string | null;
}
const browsers = new Map<string, Jar>();
let active: Jar = { cookie: null, csrf: null };
// Tokens CSRF que o app recebeu; só esses são trocados pelo token do navegador certo.
const issued = new Set<string>();
let realFetch: typeof fetch;

async function viaBrowser(
  jar: Jar,
  path: string,
  init: RequestInit = {},
): Promise<Response> {
  const headers = new Headers(init.headers);
  if (jar.cookie) headers.set("Cookie", jar.cookie);
  const res = await realFetch(origin + path, { ...init, headers });
  for (const line of res.headers.getSetCookie()) {
    const pair = line.split(";")[0];
    const [name, value] = pair.split("=");
    // Cookie apagado no logout chega vazio (Max-Age=0).
    if (name === "NIMBO_SESSION") jar.cookie = value ? pair : null;
  }
  return res;
}

async function csrfOf(jar: Jar): Promise<string> {
  if (!jar.csrf) {
    const body = await (await viaBrowser(jar, "/api/auth/csrf")).json();
    jar.csrf = String(body.token);
    issued.add(jar.csrf);
  }
  return jar.csrf;
}

function browserFor(path: string, init?: RequestInit): Jar {
  let id = /^\/api\/accounts\/([0-9a-f-]{36})/i.exec(path)?.[1];
  if (path === "/api/transfers" && typeof init?.body === "string")
    id = JSON.parse(init.body).fromAccountId;
  return (id && browsers.get(id.toLowerCase())) || active;
}

async function browserFetch(
  path: string,
  init: RequestInit = {},
): Promise<Response> {
  if (path === "/api/auth/csrf") {
    active.csrf = null;
    return new Response(
      JSON.stringify({
        headerName: "X-CSRF-TOKEN",
        token: await csrfOf(active),
      }),
      {
        status: 200,
        headers: { "Content-Type": "application/json" },
      },
    );
  }
  const jar = browserFor(path, init);
  const headers = { ...(init.headers as Record<string, string> | undefined) };
  // O app mandou o token que tinha em memória; aqui vale o token da sessão desse navegador.
  // Sem cabeçalho, nada é acrescentado e o servidor recusa como faria com o navegador.
  if (headers["X-CSRF-TOKEN"] && issued.has(headers["X-CSRF-TOKEN"]))
    headers["X-CSRF-TOKEN"] = await csrfOf(jar);
  const res = await viaBrowser(jar, path, { ...init, headers });
  if ((path === "/api/auth/register" || path === "/api/auth/login") && res.ok) {
    // O login troca a sessão e o token CSRF.
    jar.csrf = null;
    const user = await res.clone().json();
    browsers.set(String(user.accountId).toLowerCase(), jar);
  }
  return res;
}

/** Cria um usuário fictício novo, num navegador novo, pelo cadastro real; devolve o ID da conta. */
async function createAccount(): Promise<string> {
  active = { cookie: null, csrf: null };
  forgetCsrf();
  const tag = crypto.randomUUID().slice(0, 8);
  const user = await register({
    email: `int.${tag}@nimbo.test`,
    holderName: NAMES[Number.parseInt(tag, 16) % NAMES.length],
    password: TEST_PASSWORD,
    passwordConfirmation: TEST_PASSWORD,
  });
  return user.accountId;
}

describe.runIf(enabled)("fluxo real via proxy do Vite", () => {
  beforeAll(() => {
    realFetch = globalThis.fetch;
    vi.stubGlobal("fetch", (input: string, init?: RequestInit) =>
      browserFetch(input, init),
    );
  });

  async function rejected(promise: Promise<unknown>): Promise<ApiError> {
    const error = await promise.catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    return error as ApiError;
  }

  it("connects card, secure details, purchases, invoices, loans and score to the real API", async () => {
    const account = await createAccount();
    await deposit(account, 200_000);
    const opening = await getCreditProfile(account);
    expect(opening.score).toBe(600);
    expect(opening.simulatedIncomeCents).toBe(150_000);
    expect((await getCreditCard(account)).issued).toBe(false);
    const card = await issueCreditCard(
      account,
      await tokenFor(account, { type: "CARD_ISSUE" }),
    );
    expect(card.availableLimitCents).toBe(20_000);
    expect((await getCardAccess(account)).remainingSeconds).toBeGreaterThan(0);
    expect((await revealCardDetails(account)).simulated).toBe(true);
    expect(opening.maximumLoan12MonthsCents % 10000).toBe(0);
    expect(
      (await rejected(revealCardDetails(account, "invalid-token"))).kind,
    ).toBe("authorization");
    const details = await revealCardDetails(
      account,
      await tokenFor(account, { type: "CARD_DETAILS" }),
    );
    expect(details).toMatchObject({ simulated: true, cvv: "SIM" });
    expect(details.cardNumber).toMatch(/^NIMBO-DEMO-/);
    const buyIntent = {
      type: "CARD_PURCHASE",
      amountCents: 9999,
      description: "Cafe ficticio",
      installments: 3,
    } as const;
    let lost = false;
    let originalPurchase: string | undefined;
    try {
      vi.stubGlobal("fetch", async (path: string, init?: RequestInit) => {
        const response = await browserFetch(path, init);
        if (
          path === "/api/accounts/" + account + "/credit/card/purchases" &&
          response.ok &&
          !lost
        ) {
          originalPurchase = (await response.clone().json()).purchaseId;
          lost = true;
          throw new Error(
            "Simulated response loss after credit purchase commit",
          );
        }
        return response;
      });
      const failure = await rejected(
        makeCardPurchase(
          account,
          9999,
          "Cafe ficticio",
          3,
          await tokenFor(account, buyIntent),
        ),
      );
      expect(failure.uncertain).toBe(true);
      const replay = await makeCardPurchase(
        account,
        9999,
        "Cafe ficticio",
        3,
        await tokenFor(account, buyIntent),
      );
      expect(replay.purchaseId).toBe(originalPurchase);
    } finally {
      vi.stubGlobal("fetch", (input: string, init?: RequestInit) =>
        browserFetch(input, init),
      );
    }
    expect((await getCreditCard(account)).availableLimitCents).toBe(10001);
    const invoices = await listCreditInvoices(account);
    expect(invoices).toHaveLength(3);
    expect(invoices[0].totalCents).toBe(3333);
    await payCreditInvoice(
      account,
      invoices[0].month,
      1000,
      await tokenFor(account, {
        type: "CARD_PAYMENT",
        amountCents: 1000,
        description: invoices[0].month,
      }),
    );
    expect((await getCreditCard(account)).availableLimitCents).toBe(11001);
    expect(
      (
        await setCreditCardLock(
          account,
          true,
          await tokenFor(account, { type: "CARD_LOCK" }),
        )
      ).locked,
    ).toBe(true);
    expect(
      (
        await setCreditCardLock(
          account,
          false,
          await tokenFor(account, { type: "CARD_UNLOCK" }),
        )
      ).locked,
    ).toBe(false);
    const quote = await quoteLoan(account, 20000, 12);
    expect(quote.totalCents).toBe(quote.installmentCents * 12);
    const loan = await contractLoan(
      account,
      quote.quoteId,
      quote.principalCents,
      await tokenFor(account, {
        type: "LOAN_CONTRACT",
        amountCents: quote.principalCents,
        toAccountId: quote.quoteId,
      }),
    );
    expect(loan.installments).toHaveLength(12);
    const p = loan.installments[0];
    const paid = await payLoanInstallment(
      account,
      loan.loanId,
      p.number,
      p.amountCents,
      await tokenFor(account, {
        type: "LOAN_REPAYMENT",
        amountCents: p.amountCents,
        toAccountId: loan.loanId,
        installments: p.number,
      }),
    );
    expect(paid.transaction.type).toBe("LOAN_REPAYMENT");
    expect((await listCreditLoans(account))[0].installments[0].status).toBe(
      "PAID",
    );
    const statement = await getStatement(account);
    expect(statement.transactions.map((t) => t.type)).toEqual([
      "DEPOSIT",
      "CARD_PAYMENT",
      "LOAN_DISBURSEMENT",
      "LOAN_REPAYMENT",
    ]);
    expect((await getCreditProfile(account)).simulatedIncomeCents).toBe(
      opening.simulatedIncomeCents,
    );
  });

  it("loads bounded statement pages through the proxy and preserves the original ledger", async () => {
    const account = await createAccount();
    const entries = [];
    for (let i = 0; i < 53; i++) entries.push(await deposit(account, 100));
    const home = await getStatementPage(account, { limit: 4 });
    expect(home.transactions.map((t) => t.transactionId)).toEqual(
      entries.slice(-4).map((t) => t.transactionId),
    );
    expect(home.balanceCents).toBe(5300);
    const newest = await getStatementPage(account, { q: "CRÉDITO DE TESTE" });
    expect(newest.transactions).toHaveLength(50);
    expect(newest.nextCursor).toBeTruthy();
    const older = await getStatementPage(account, {
      q: "credito de teste",
      before: newest.nextCursor!,
    });
    expect(older.nextCursor).toBeNull();
    expect(
      [...older.transactions, ...newest.transactions].map(
        (t) => t.transactionId,
      ),
    ).toEqual(entries.map((t) => t.transactionId));
    expect((await getStatement(account)).transactions).toHaveLength(53);
  });

  it("anticipates the last future installments with a discount and restores the nominal limit", async () => {
    const account = await createAccount();
    await deposit(account, 100000);
    const card = await issueCreditCard(
      account,
      await tokenFor(account, { type: "CARD_ISSUE" }),
    );
    const purchase = {
      type: "CARD_PURCHASE",
      amountCents: 12000,
      description: "Loja fictícia",
      installments: 3,
    } as const;
    await makeCardPurchase(
      account,
      purchase.amountCents,
      purchase.description,
      purchase.installments,
      await tokenFor(account, purchase),
    );
    const options = await getAnticipationOptions(account);
    expect(options.availableInstallments).toBe(2);
    const quote = await quoteAnticipation(account, 2);
    expect(quote.lines.map((line) => line.installmentNumber)).toEqual([3, 2]);
    expect(quote.nominalCents).toBe(8000);
    expect(quote.discountCents).toBe(120);
    expect(quote.amountCents).toBe(7880);
    const balance = await getBalance(account);
    const token = await tokenFor(account, {
      type: "CARD_ANTICIPATION",
      amountCents: quote.amountCents,
      toAccountId: quote.quoteId,
    });
    const paid = await payAnticipation(
      account,
      quote.quoteId,
      quote.amountCents,
      token,
    );
    expect(paid.discountCents).toBe(120);
    expect(await getBalance(account)).toBe(balance - 7880);
    expect((await getCreditCard(account)).availableLimitCents).toBe(
      card.availableLimitCents! - 4000,
    );
    expect((await getAnticipationOptions(account)).availableInstallments).toBe(
      0,
    );
    expect(
      (await getStatement(account)).transactions.some(
        (t) => t.type === "CARD_ANTICIPATION",
      ),
    ).toBe(true);
  });

  it("draws read-only catalog scenarios, then purchases only the exact selected scenario confirmed by the user", async () => {
    const account = await createAccount();
    await issueCreditCard(
      account,
      await tokenFor(account, { type: "CARD_ISSUE" }),
    );
    const first = await getRandomCreditPurchase(account);
    expect(first.amountCents).toBeLessThanOrEqual(20000);
    const picked = await getRandomCreditPurchase(account, first.catalogId);
    expect(picked.catalogId).not.toBe(first.catalogId);
    expect(picked.story.length).toBeGreaterThan(10);
    expect(picked.amountCents).toBeLessThanOrEqual(20000);
    expect((await getCreditCard(account)).usedLimitCents).toBe(0);
    const installments = Math.min(2, picked.maxInstallments);
    const op: Extract<MovementOperation, { type: "CARD_PURCHASE" }> = {
      type: "CARD_PURCHASE",
      amountCents: picked.amountCents,
      description: picked.merchant,
      installments,
      toAccountId: picked.catalogId,
    };
    await tokenFor(account, op);
    const recent = await authorizeRecentPurchase(account, op);
    expect(recent.method).toBe("RECENT_PURCHASE");
    const bought = await makeCardPurchase(
      account,
      picked.amountCents,
      picked.merchant,
      installments,
      recent.token,
      picked.catalogId,
    );
    expect(bought.catalogId).toBe(picked.catalogId);
    expect(bought.itemName).toBe(picked.itemName);
    expect((await getCreditCard(account)).usedLimitCents).toBe(
      picked.amountCents,
    );
    expect(await getBalance(account)).toBe(0);
  });

  it("abre contas, movimenta e confere extrato e saldos", async () => {
    const me = await createAccount();
    const friend = await createAccount();

    const d = await deposit(me, parseBRL("150,29")!);
    expect(d.balanceAfterCents).toBe(15029);

    const w = await withdraw(me, parseBRL("0,29")!);
    expect(w.balanceAfterCents).toBe(15000);

    const t = await transfer(me, friend, parseBRL("100,00")!);
    expect(t).toMatchObject({
      type: "TRANSFER_OUT",
      amountCents: 10000,
      balanceAfterCents: 5000,
    });
    expect(t.counterpartyAccountId).toBe(friend);

    const mine = await getStatement(me);
    expect(mine.balanceCents).toBe(5000);
    expect(mine.transactions.map((x) => x.type)).toEqual([
      "DEPOSIT",
      "WITHDRAWAL",
      "TRANSFER_OUT",
    ]);

    expect(await getBalance(friend)).toBe(10000);
    const theirs = await getStatement(friend);
    expect(theirs.transactions[0]).toMatchObject({
      type: "TRANSFER_IN",
      transactionId: t.transactionId,
    });
  });

  it("recupera um Pix cuja resposta se perdeu depois do commit sem debitar novamente", async () => {
    const payer = await createAccount();
    const receiver = await createAccount();
    await deposit(payer, 1000);
    const key = await registerPixKey(
      receiver,
      `retry.${crypto.randomUUID().slice(0, 8)}@nimbo.test`,
    );
    const recipient = await lookupPixRecipient(payer, key.value);
    const pix = {
      key: recipient.key,
      keyType: recipient.keyType,
      keyId: recipient.keyId,
      amountCents: 400,
    };
    let originalId: string | undefined;
    try {
      vi.stubGlobal("fetch", async (path: string, init?: RequestInit) => {
        const response = await browserFetch(path, init);
        if (
          path === `/api/accounts/${payer}/pix/transfers` &&
          response.ok &&
          originalId === undefined
        ) {
          originalId = (await response.clone().json()).transactionId;
          // O backend confirmou, mas simulamos a perda da resposta antes de o app recebê-la.
          throw new TypeError("Conexão interrompida após commit");
        }
        return response;
      });
      expect((await rejected(sendPix(payer, pix))).uncertain).toBe(true);
      expect(await getBalance(payer)).toBe(600);
      const recovered = await sendPix(payer, pix);
      expect(recovered.transactionId).toBe(originalId);
      expect(await getBalance(payer)).toBe(600);
      expect(await getBalance(receiver)).toBe(400);
      expect((await getStatement(payer)).transactions).toHaveLength(2);
      expect((await getStatement(receiver)).transactions).toHaveLength(1);
    } finally {
      vi.stubGlobal("fetch", (path: string, init?: RequestInit) =>
        browserFetch(path, init),
      );
    }
  });

  it("consulta o Pix perdido sem enviar outro POST e depois permite um novo pagamento igual", async () => {
    const payer = await createAccount();
    const receiver = await createAccount();
    await deposit(payer, 1000);
    const key = await registerPixKey(
      receiver,
      `status.${crypto.randomUUID().slice(0, 8)}@nimbo.test`,
    );
    const recipient = await lookupPixRecipient(payer, key.value);
    const pix = {
      key: recipient.key,
      keyType: recipient.keyType,
      keyId: recipient.keyId,
      amountCents: 200,
    };
    let originalId: string | undefined;
    let posts = 0;
    try {
      vi.stubGlobal("fetch", async (path: string, init?: RequestInit) => {
        const response = await browserFetch(path, init);
        if (path === `/api/accounts/${payer}/pix/transfers` && response.ok) {
          posts++;
          if (posts === 1) {
            originalId = (await response.clone().json()).transactionId;
            throw new TypeError("Resposta perdida após efetivar o Pix");
          }
        }
        return response;
      });
      const error = await rejected(sendPix(payer, pix));
      expect(error.uncertain).toBe(true);
      expect(error.pendingPixId).toBeTruthy();
      const recovered = await checkPendingPix(payer, error.pendingPixId!);
      expect(recovered?.transactionId).toBe(originalId);
      expect(posts).toBe(1);
      expect(await getBalance(payer)).toBe(800);
      expect(await getBalance(receiver)).toBe(200);
      const next = await sendPix(payer, pix);
      expect(next.transactionId).not.toBe(originalId);
      expect(posts).toBe(2);
      expect(await getBalance(payer)).toBe(600);
      expect(await getBalance(receiver)).toBe(400);
      expect(await checkPendingPix(payer, crypto.randomUUID())).toBeNull();
    } finally {
      vi.stubGlobal("fetch", (path: string, init?: RequestInit) =>
        browserFetch(path, init),
      );
    }
  });

  it("traduz as recusas da API", async () => {
    const me = await createAccount();
    const other = await createAccount();
    const ghost = "00000000-0000-4000-8000-000000000000";

    expect((await rejected(withdraw(me, 1))).kind).toBe("insufficient_funds");
    expect((await rejected(transfer(me, other, 1))).kind).toBe(
      "insufficient_funds",
    );
    expect((await rejected(transfer(me, me, 1))).kind).toBe("self_transfer");
    expect((await rejected(transfer(me, ghost, 1))).kind).toBe(
      "recipient_not_found",
    );
    // Conta que não é da sessão (exista ou não) dá 403 igual, sem revelar se o ID existe.
    const notMine = await rejected(getStatement(ghost));
    expect(notMine.kind).toBe("forbidden");
    expect(notMine.detail).not.toContain(ghost);
    expect((await rejected(getBalance(ghost))).kind).toBe("forbidden");
    expect((await rejected(deposit(me, 0))).kind).toBe("invalid");

    await deposit(me, 2_147_483_647);
    expect((await rejected(deposit(me, 1))).kind).toBe("limit");

    // Nenhuma recusa altera o extrato.
    expect((await getStatement(me)).transactions).toHaveLength(1);
  });

  it("Pix simulado: chaves, consulta, envio e extrato dos dois lados", async () => {
    const me = await createAccount();
    const tag = crypto.randomUUID().slice(0, 8);
    await deposit(me, parseBRL("200,00")!);

    // Minhas chaves: e-mail detectado e normalizado, aleatória gerada no servidor, duplicata recusada.
    const email = parsePixKey(`  Eu.${tag}@NIMBO.test `);
    expect(email).toMatchObject({
      ok: true,
      type: "EMAIL",
      value: `eu.${tag}@nimbo.test`,
    });
    const own = await registerPixKey(me, `eu.${tag}@nimbo.test`);
    const random = await createRandomPixKey(me);
    expect(random.type).toBe("RANDOM");
    expect((await listPixKeys(me)).map((k) => k.type)).toEqual([
      "EMAIL",
      "RANDOM",
    ]);

    const demo = await createDemoRecipient();
    const demoEmail = demo.keys.find((k) => k.type === "EMAIL")!;
    expect(
      (await rejected(registerPixKey(me, demoEmail.value.toUpperCase()))).kind,
    ).toBe("pix_key_taken");

    // Consulta mostra nome, chave e o keyId do registro; a própria chave e chaves inexistentes são recusadas.
    const recipient = await lookupPixRecipient(me, demoEmail.value);
    expect(recipient).toEqual({
      keyId: demoEmail.keyId,
      holderName: demo.holderName,
      keyType: "EMAIL",
      key: demoEmail.value,
    });
    expect((await rejected(lookupPixRecipient(me, own.value))).kind).toBe(
      "self_transfer",
    );
    expect(
      (await rejected(lookupPixRecipient(me, `ninguem.${tag}@nimbo.test`)))
        .kind,
    ).toBe("pix_key_not_found");
    expect((await rejected(lookupPixRecipient(me, "11900000083"))).kind).toBe(
      "pix_key_ambiguous",
    );

    const tx = await sendPix(me, {
      key: recipient.key,
      keyType: recipient.keyType,
      keyId: recipient.keyId,
      amountCents: parseBRL("12,50")!,
      description: "Almoço de sexta",
    });
    expect(tx).toMatchObject({
      type: "TRANSFER_OUT",
      balanceAfterCents: 18750,
      counterpartyName: demo.holderName,
    });
    const { key, keyId } = recipient;
    expect(
      (await rejected(sendPix(me, { key, keyId, amountCents: 999_999 }))).kind,
    ).toBe("insufficient_funds");
    expect(
      (await rejected(sendPix(me, { key, keyId, amountCents: 0 }))).kind,
    ).toBe("invalid");

    // O extrato real alimenta a busca: nome sem acento e descrição em maiúsculas.
    const mine = await getStatement(me);
    expect(mine.balanceCents).toBe(18750);
    const today = toDateInput(new Date());
    const firstName = normalizeText(demo.holderName.split(" ")[0]);
    expect(
      filterTransactions(mine.transactions, {
        start: today,
        end: today,
        query: firstName,
      }),
    ).toHaveLength(1);
    expect(
      filterTransactions(mine.transactions, {
        start: today,
        end: today,
        query: "ALMOCO",
      }),
    ).toHaveLength(1);

    // O ID da conta de quem recebe não aparece na resposta do Pix.
    expect(tx.counterpartyAccountId).toBeNull();

    // Outra conta nossa, com celular fictício, recebe e devolve pela minha chave aleatória.
    const friend = await createAccount();
    const phone = await registerPixKey(
      friend,
      `+55 11 9${String(Date.now()).slice(-8)}`,
    );
    expect(phone.value).toMatch(/^\+55119\d{8}$/);
    const friendRecipient = await lookupPixRecipient(me, phone.value);
    expect(friendRecipient.keyId).toBe(phone.keyId);
    await sendPix(me, {
      key: phone.value,
      keyId: phone.keyId,
      amountCents: 1000,
      description: "Presente",
    });
    const theirs = await getStatement(friend);
    expect(theirs.transactions[0]).toMatchObject({
      type: "TRANSFER_IN",
      counterpartyName: mine.holderName,
      counterpartyAccountId: null,
      description: "Presente",
      pixKeyType: "PHONE",
    });
    const back = await sendPix(friend, {
      key: random.value.toUpperCase(),
      keyId: random.keyId,
      amountCents: 250,
    });
    expect(back.counterpartyName).toBe(mine.holderName);
    expect(await getBalance(me)).toBe(18000);

    // Chave removida deixa de receber, mesmo com o keyId da consulta anterior.
    await removePixKey(me, random.keyId);
    expect(
      (
        await rejected(
          sendPix(friend, {
            key: random.value,
            keyId: random.keyId,
            amountCents: 1,
          }),
        )
      ).kind,
    ).toBe("pix_key_changed");
    expect(
      (await rejected(lookupPixRecipient(friend, random.value))).kind,
    ).toBe("pix_key_not_found");
  });

  it("Pix: chave recadastrada depois da consulta exige nova consulta", async () => {
    const me = await createAccount();
    const first = await createAccount();
    const second = await createAccount();
    await deposit(me, 1000);
    const email = `troca.${crypto.randomUUID().slice(0, 8)}@nimbo.test`;
    const original = await registerPixKey(first, email);
    const looked = await lookupPixRecipient(me, email);
    const firstName = (await getStatement(first)).holderName;
    expect(looked).toMatchObject({
      keyId: original.keyId,
      holderName: firstName,
    });

    // Recadastro pela mesma conta: outro keyId, a confirmação antiga é recusada.
    await removePixKey(first, original.keyId);
    const again = await registerPixKey(first, email);
    expect(again.keyId).not.toBe(original.keyId);
    expect(
      (
        await rejected(
          sendPix(me, { key: email, keyId: looked.keyId, amountCents: 100 }),
        )
      ).kind,
    ).toBe("pix_key_changed");

    // Recadastro por outra conta: a confirmação antiga também não leva dinheiro ao novo titular.
    await removePixKey(first, again.keyId);
    await registerPixKey(second, email);
    expect(
      (
        await rejected(
          sendPix(me, { key: email, keyId: looked.keyId, amountCents: 100 }),
        )
      ).kind,
    ).toBe("pix_key_changed");
    expect(await getBalance(me)).toBe(1000);
    expect(await getBalance(first)).toBe(0);
    expect(await getBalance(second)).toBe(0);
    expect((await getStatement(me)).transactions).toHaveLength(1);

    // Sem keyId não há envio.
    const missing = { key: email, amountCents: 100 } as unknown as Parameters<
      typeof sendPix
    >[1];
    expect((await rejected(sendPix(me, missing))).kind).toBe("pix_key_changed");

    // Nova consulta mostra o titular atual e libera o envio para ele.
    const fresh = await lookupPixRecipient(me, email);
    expect(fresh.holderName).toBe((await getStatement(second)).holderName);
    await sendPix(me, { key: email, keyId: fresh.keyId, amountCents: 100 });
    expect(await getBalance(second)).toBe(100);
    expect(await getBalance(first)).toBe(0);
  });

  it("QR Code do Nimbo: gera, lê dos pixels, confere o keyId atual e paga; código antigo deixa de valer", async () => {
    const payer = await createAccount();
    const receiver = await createAccount();
    await deposit(payer, 5000);
    const email = `qr.${crypto.randomUUID().slice(0, 8)}@nimbo.test`;
    await registerPixKey(receiver, email);
    const [key] = await listPixKeys(receiver);

    // Como na tela Gerar QR Code: chave cadastrada, valor com centavos.
    const text = encodePixCode({
      keyType: key.type,
      key: key.value,
      keyId: key.keyId,
      amountCents: 1999,
    });
    const { data, side } = qrPixels(text);
    const parsed = parsePixCode(decodeQrPixels(data, side, side)!);
    expect(parsed.ok).toBe(true);
    if (!parsed.ok) return;

    // Como no pagamento: consulta atual, compara o keyId e só então envia.
    const found = await lookupPixRecipient(
      payer,
      parsed.code.key,
      parsed.code.keyType,
    );
    expect(found.keyId).toBe(parsed.code.keyId);
    expect(found.holderName).toBe((await getStatement(receiver)).holderName);
    const tx = await sendPix(payer, {
      key: found.key,
      keyType: found.keyType,
      keyId: found.keyId,
      amountCents: parsed.code.amountCents!,
    });
    expect(tx.balanceAfterCents).toBe(3001);
    expect(await getBalance(receiver)).toBe(1999);

    // Recadastro da mesma chave: o código antigo não bate mais com a consulta nem com o envio.
    await removePixKey(receiver, key.keyId);
    await registerPixKey(receiver, email);
    const again = await lookupPixRecipient(payer, email);
    expect(again.keyId).not.toBe(parsed.code.keyId);
    const stale = { key: email, keyId: parsed.code.keyId, amountCents: 1 };
    expect((await rejected(sendPix(payer, stale))).kind).toBe(
      "pix_key_changed",
    );
    expect(await getBalance(payer)).toBe(3001);
  });

  it("confirmação: sem token, PIN errado, token adulterado ou repetido nunca movem dinheiro", async () => {
    const me = await createAccount();
    const friend = await createAccount();
    await deposit(me, 1000);

    // Sem token, nas três rotas de saída.
    expect((await rejected(rawWithdraw(me, 100, ""))).kind).toBe(
      "authorization",
    );
    expect((await rejected(rawTransfer(me, friend, 100, ""))).kind).toBe(
      "authorization",
    );
    const demo = await createDemoRecipient();
    const key = demo.keys[0];
    const pix = {
      key: key.value,
      keyType: key.type,
      keyId: key.keyId,
      amountCents: 100,
    };
    expect((await rejected(rawSendPix(me, pix, ""))).kind).toBe(
      "authorization",
    );

    // Sem PIN cadastrado não há autorização; depois, PIN errado conta tentativas.
    expect(
      (await rejected(authorizeWithPin(me, TEST_PIN, { type: "PIX", ...pix })))
        .kind,
    ).toBe("pin_not_configured");
    await createPin(me, TEST_PIN, TEST_PIN);
    const wrong = await rejected(
      authorizeWithPin(me, "975310", { type: "PIX", ...pix }),
    );
    expect(wrong.kind).toBe("pin_incorrect");
    expect(wrong.info.remainingAttempts).toBe(4);

    // Token de 1,00 usado para 2,00: recusado e queimado.
    const token = await tokenFor(me, { type: "PIX", ...pix });
    expect(
      (await rejected(rawSendPix(me, { ...pix, amountCents: 200 }, token)))
        .kind,
    ).toBe("authorization");
    expect((await rejected(rawSendPix(me, pix, token))).kind).toBe(
      "authorization",
    );

    // Token certo passa uma vez; o replay é recusado.
    const good = await tokenFor(me, { type: "PIX", ...pix });
    await rawSendPix(me, pix, good);
    expect((await rejected(rawSendPix(me, pix, good))).message).toContain(
      "já foi usada",
    );

    expect(await getBalance(me)).toBe(900);
    expect((await getStatement(me)).transactions).toHaveLength(2);
    expect((await getSecurity(me)).pinConfigured).toBe(true);
  });

  it("sessão real: cookie HttpOnly, CSRF obrigatório, dono da conta e logout que invalida", async () => {
    const me = await createAccount();
    const mine = browsers.get(me)!;
    const friend = await createAccount();
    expect(mine.cookie).toMatch(/^NIMBO_SESSION=/);

    // O cookie vem HttpOnly e SameSite=Strict; nada de token na URL ou no corpo do login.
    const anon: Jar = { cookie: null, csrf: null };
    const token = await csrfOf(anon);
    const email = `int.login.${crypto.randomUUID().slice(0, 8)}@nimbo.test`;
    const created = await viaBrowser(anon, "/api/auth/register", {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-CSRF-TOKEN": token },
      body: JSON.stringify({
        email,
        holderName: "Lia Cirro",
        password: TEST_PASSWORD,
        passwordConfirmation: TEST_PASSWORD,
      }),
    });
    expect(created.status).toBe(201);
    const cookieLine = created.headers
      .getSetCookie()
      .find((c) => c.startsWith("NIMBO_SESSION="))!;
    expect(cookieLine).toMatch(/HttpOnly/i);
    expect(cookieLine).toMatch(/SameSite=Strict/i);
    expect(await created.clone().text()).not.toContain(TEST_PASSWORD);
    expect(created.headers.get("Cache-Control")).toMatch(/no-store/);

    // Sem CSRF a mutação é recusada antes de executar.
    const noCsrf = await viaBrowser(mine, `/api/accounts/${me}/deposits`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: '{"amountCents":100}',
    });
    expect(noCsrf.status).toBe(403);
    expect((await noCsrf.json()).code).toBe("CSRF_INVALID");

    // Sem cookie: 401. Com a sessão de outra pessoa: 403, sem dados.
    expect(
      (
        await viaBrowser(
          { cookie: null, csrf: null },
          `/api/accounts/${me}/statement`,
        )
      ).status,
    ).toBe(401);
    const stolen = await viaBrowser(
      browsers.get(friend)!,
      `/api/accounts/${me}/statement`,
    );
    expect(stolen.status).toBe(403);
    expect(await stolen.text()).not.toContain("balanceCents");
    expect(await getBalance(me)).toBe(0);

    // Logout pelo cliente do app: o cookie antigo deixa de valer no servidor.
    active = mine;
    forgetCsrf();
    expect((await currentUser()).accountId).toBe(me);
    const oldCookie = mine.cookie;
    await logout();
    expect(mine.cookie).toBeNull();
    const replay = await viaBrowser(
      { cookie: oldCookie, csrf: null },
      `/api/accounts/${me}/statement`,
    );
    expect(replay.status).toBe(401);
    expect((await rejected(currentUser())).kind).toBe("unauthenticated");
  });

  it("moves reserve funds both ways with exact PIN, separate balance, and statement receipt", async () => {
    const me = await createAccount();
    await deposit(me, 10000);
    const saved = await saveReserve(
      me,
      4500,
      await tokenFor(me, { type: "RESERVE_SAVE", amountCents: 4500 }),
    );
    expect(saved.type).toBe("RESERVE_SAVE");
    expect(await getReserve(me)).toEqual({
      availableCents: 5500,
      reservedCents: 4500,
    });
    expect(await getBalance(me)).toBe(5500);
    const wrong = await tokenFor(me, {
      type: "RESERVE_SAVE",
      amountCents: 2000,
    });
    expect((await rejected(redeemReserve(me, 2000, wrong))).kind).toBe(
      "authorization",
    );
    const redeemed = await redeemReserve(
      me,
      2000,
      await tokenFor(me, { type: "RESERVE_REDEEM", amountCents: 2000 }),
    );
    expect(redeemed.type).toBe("RESERVE_REDEEM");
    expect(await getReserve(me)).toEqual({
      availableCents: 7500,
      reservedCents: 2500,
    });
    expect(
      (await getStatementPage(me, { q: "nimbo reserva" })).transactions.map(
        (t) => t.type,
      ),
    ).toEqual(["RESERVE_SAVE", "RESERVE_REDEEM"]);
  });

  it("Gerar QR Code: escolhe a chave sozinho e só cria uma aleatória quando não há nenhuma", async () => {
    // Conta sem chaves: cria uma aleatória, e a próxima geração reaproveita a mesma.
    const empty = await createAccount();
    const created = await receiveKey(empty);
    expect(created.type).toBe("RANDOM");
    expect((await receiveKey(empty)).keyId).toBe(created.keyId);
    expect(await listPixKeys(empty)).toHaveLength(1);

    // Conta com e-mail: usa o e-mail; depois de ganhar uma aleatória, passa a preferi-la.
    const withEmail = await createAccount();
    const email = await registerPixKey(
      withEmail,
      `auto.${crypto.randomUUID().slice(0, 8)}@nimbo.test`,
    );
    expect((await receiveKey(withEmail)).keyId).toBe(email.keyId);
    const random = await createRandomPixKey(withEmail);
    expect((await receiveKey(withEmail)).keyId).toBe(random.keyId);
    expect(await listPixKeys(withEmail)).toHaveLength(2);
    // Nada disso movimenta saldo.
    expect(await getBalance(empty)).toBe(0);
    expect(await getBalance(withEmail)).toBe(0);
  });
});
