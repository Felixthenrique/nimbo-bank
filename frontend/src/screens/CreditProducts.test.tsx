// @vitest-environment jsdom
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { CreditCardScreen, shouldAttemptRecentCardRead } from "./CreditCard";
import { LoanScreen } from "./Loan";
import { ScoreScreen, scoreAppearance } from "./Score";
import {
  forgetCsrf,
  makeCardPurchase,
  hasPendingCredit,
  type CreditProfile,
  type CreditCard,
} from "../api";
import { withCsrf } from "../testing/csrf";
import { illustrativeCardDetails } from "../demoCard";

const ID = "11111111-1111-4111-8111-111111111111";
const BASE = "/api/accounts/" + ID;
const DEMO_DISPLAY = illustrativeCardDetails("NIMBO-DEMO-A123", ID);
const card: CreditCard = {
  issued: true,
  holderName: "Lia Cirro",
  totalLimitCents: 150000,
  availableLimitCents: 138000,
  usedLimitCents: 12000,
  maskedNumber: "NIMBO •••• A123",
  blocked: false,
  locked: false,
  closingDate: "2027-01-20",
  dueDate: "2027-02-05",
  currentInvoiceCents: 12000,
};
const profile: CreditProfile = {
  score: 600,
  riskTier: "MEDIUM",
  simulatedIncomeCents: 300000,
  referenceBalanceCents: 500000,
  starterLimitCents: 150000,
  outstandingDebtCents: 12000,
  monthlyCommitmentCents: 12000,
  monthlyCapacityCents: 75000,
  installmentBudgetCents: 63000,
  loanRateBps: 300,
  maximumLoan12MonthsCents: 412345,
  overdue: false,
  paidLate: 0,
  paidOnTime: 3,
};
const invoice = {
  month: "2027-02",
  closingDate: "2027-01-20",
  dueDate: "2027-02-05",
  totalCents: 12000,
  paidCents: 0,
  remainingCents: 12000,
  status: "OPEN",
  purchases: [
    {
      purchaseId: "purchase",
      merchant: "Mercado",
      amountCents: 12000,
      installments: 1,
      installmentNumber: 1,
      purchasedAt: "2027-01-10T10:00:00Z",
    },
  ],
};
const authState = {
  pinConfigured: true,
  pinLocked: false,
  remainingAttempts: 5,
  retryAfterSeconds: null,
  device: { enabled: false, rpId: "localhost", credentials: [] },
};
const quote = {
  quoteId: "quote-id",
  principalCents: 40000,
  months: 24,
  rateBps: 300,
  installmentCents: 2362,
  totalCents: 56688,
  totalInterestCents: 16688,
  expiresAt: "2099-01-01T00:00:00Z",
  simulated: true,
};
const loan = {
  loanId: "loan-id",
  quoteId: "quote-id",
  principalCents: 40000,
  months: 24,
  rateBps: 300,
  installmentCents: 2362,
  totalCents: 56688,
  remainingCents: 56688,
  status: "ACTIVE",
  contractedAt: "2026-12-29T10:00:00Z",
  installments: [
    {
      number: 1,
      dueDate: "2027-01-29",
      amountCents: 2362,
      status: "PENDING",
      paidOn: null,
    },
  ],
};
const response = (value: unknown, status = 200) =>
  new Response(JSON.stringify(value), {
    status,
    headers: { "Content-Type": "application/json" },
  });
let fetchMock: ReturnType<typeof vi.fn>;
let score = 600;
let loans: unknown[] = [];
let currentCard: CreditCard;
let currentInvoice: typeof invoice;
let accessExpiry = 0;
let recentPurchaseExpiry = 0;
let catalogIndex = 0;
const catalog = [
  {
    catalogId: "a1",
    itemName: "Café com uma amiga",
    merchant: "Cafeteria do Bairro",
    category: "Alimentação",
    story: "Você saiu para tomar café com uma amiga.",
    amountCents: 4790,
    maxInstallments: 1,
  },
  {
    catalogId: "b2",
    itemName: "Pacote de férias",
    merchant: "Agência Nuvem",
    category: "Viagem",
    story: "Você reservou suas férias.",
    amountCents: 899900,
    maxInstallments: 12,
  },
  {
    catalogId: "c3",
    itemName: "Camisa para entrevista",
    merchant: "Loja Casual",
    category: "Moda",
    story: "Você comprou uma camisa para a entrevista.",
    amountCents: 16990,
    maxInstallments: 3,
  },
];
beforeEach(() => {
  localStorage.clear();
  forgetCsrf();
  score = 600;
  loans = [];
  currentCard = { ...card };
  currentInvoice = { ...invoice };
  accessExpiry = 0;
  recentPurchaseExpiry = 0;
  catalogIndex = 0;
  Object.defineProperty(document, "visibilityState", {
    configurable: true,
    value: "visible",
  });
  fetchMock = vi.fn(async (path: string, init?: RequestInit) => {
    const method = init?.method ?? "GET";
    const data = typeof init?.body === "string" ? JSON.parse(init.body) : {};
    if (path === BASE + "/security") return response(authState);
    if (path === BASE + "/security/authorizations") {
      if (data.operation.type === "CARD_PURCHASE")
        recentPurchaseExpiry = Date.now() + 300_000;
      return response(
        {
          token: "one-use-token",
          method: "PIN",
          expiresAt: "2099-01-01T00:00:00Z",
        },
        201,
      );
    }
    if (path === BASE + "/security/purchase-authorizations") {
      if (recentPurchaseExpiry <= Date.now())
        return response({ code: "RECENT_PURCHASE_REQUIRED" }, 403);
      return response(
        {
          token: "recent-use-token",
          method: "RECENT_PURCHASE",
          expiresAt: new Date(recentPurchaseExpiry).toISOString(),
        },
        201,
      );
    }
    if (path === BASE + "/credit/card" && method === "GET")
      return response(currentCard);
    if (path === BASE + "/credit/card/access")
      return response({
        expiresAt:
          accessExpiry > Date.now()
            ? new Date(accessExpiry).toISOString()
            : null,
        remainingSeconds: Math.max(
          0,
          Math.ceil((accessExpiry - Date.now()) / 1000),
        ),
      });
    if (path === BASE + "/credit/card" && method === "POST") {
      accessExpiry = Date.now() + 300_000;
      currentCard = { ...card };
      return response(currentCard);
    }
    if (path === BASE + "/credit/card/details") {
      const token = (init?.headers as Record<string, string>)?.[
        "X-Nimbo-Authorization"
      ];
      if (token) accessExpiry = Date.now() + 300_000;
      if (accessExpiry <= Date.now())
        return response({ code: "AUTHORIZATION_REQUIRED" }, 401);
      return response({
        holderName: "Lia Cirro",
        cardNumber: "NIMBO-DEMO-A123",
        cvv: "SIM",
        expiration: "2031-12",
        simulated: true,
        accessExpiresAt: new Date(accessExpiry).toISOString(),
        accessRemainingSeconds: Math.ceil((accessExpiry - Date.now()) / 1000),
      });
    }
    if (path === BASE + "/credit/card/invoices")
      return response([currentInvoice]);
    if (path === BASE + "/credit/card/invoices/2027-02/payments") {
      currentInvoice = {
        ...currentInvoice,
        paidCents: data.amountCents,
        remainingCents: 12000 - data.amountCents,
      };
      currentCard = {
        ...currentCard,
        availableLimitCents: 138000 + data.amountCents,
      };
      return response({
        month: invoice.month,
        amountCents: data.amountCents,
        transaction: {},
      });
    }
    if (path.startsWith(BASE + "/credit/card/catalog")) {
      const affordable = catalog.filter(
        (item) => item.amountCents <= (currentCard.availableLimitCents ?? 0),
      );
      if (!affordable.length)
        return response({ code: "CREDIT_CATALOG_UNAVAILABLE" }, 422);
      const item = affordable[catalogIndex++ % affordable.length];
      if (catalogIndex > 1)
        expect(path).toContain(
          "exclude=" +
            affordable[(catalogIndex - 2) % affordable.length].catalogId,
        );
      return response(item);
    }
    if (path === BASE + "/credit/card/purchases")
      return response({
        purchaseId: "new",
        merchant: data.merchant,
        amountCents: data.amountCents,
        installments: data.installments,
        purchasedAt: "2026-12-29T10:00:00Z",
        catalogId: data.catalogId,
      });
    if (path === BASE + "/credit")
      return response({
        ...profile,
        score,
        riskTier: score < 550 ? "HIGH" : score >= 750 ? "LOW" : "MEDIUM",
      });
    if (path === BASE + "/credit/loans/quote") return response(quote);
    if (path === BASE + "/credit/loans" && method === "POST") {
      loans = [loan];
      return response(loan);
    }
    if (path === BASE + "/credit/loans") return response(loans);
    throw new Error("Unexpected test request: " + path);
  });
  vi.stubGlobal("fetch", withCsrf(fetchMock));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  forgetCsrf();
  vi.unstubAllGlobals();
  localStorage.clear();
});

function calls(path: string) {
  return fetchMock.mock.calls.filter(([url]) => url === BASE + path);
}
async function confirm(label: string) {
  const pin = await screen.findByLabelText("PIN de movimentação");
  fireEvent.change(pin, { target: { value: "246810" } });
  fireEvent.click(screen.getByRole("button", { name: label }));
}
describe("Credit products", () => {
  it("confirms once, reuses the temporary access without a new PIN, and clears revealed details when hidden or backgrounded", async () => {
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={vi.fn()} />,
    );
    const eye = await screen.findByRole("button", {
      name: "Mostrar dados do cartão",
    });
    expect(screen.queryByText(DEMO_DISPLAY.number)).toBeNull();
    expect(screen.queryByText("NIMBO •••• A123")).toBeNull();
    expect(calls("/credit/card/details")).toHaveLength(0);
    fireEvent.click(eye);
    await confirm("Mostrar dados");
    expect(await screen.findByText(DEMO_DISPLAY.number)).toBeTruthy();
    expect(screen.getByText(DEMO_DISPLAY.cvv)).toBeTruthy();
    const auth = calls("/security/authorizations")[0][1];
    expect(JSON.parse(auth.body)).toEqual({
      pin: "246810",
      operation: { type: "CARD_DETAILS" },
    });
    const reveal = calls("/credit/card/details")[0][1];
    expect(reveal.headers["X-Nimbo-Authorization"]).toBe("one-use-token");
    expect(reveal.headers["Idempotency-Key"]).toBeUndefined();
    expect(localStorage.length).toBe(0);
    expect(
      document.querySelector(".credit-card-flipper.is-flipped"),
    ).not.toBeNull();
    fireEvent.click(
      screen.getByRole("button", { name: "Ocultar dados do cartão" }),
    );
    expect(screen.queryByText(DEMO_DISPLAY.number)).toBeNull();
    fireEvent.click(
      screen.getByRole("button", { name: "Mostrar dados do cartão" }),
    );
    expect(await screen.findByText(DEMO_DISPLAY.number)).toBeTruthy();
    expect(calls("/security/authorizations")).toHaveLength(1);
    expect(
      calls("/credit/card/details")[1][1].headers["X-Nimbo-Authorization"],
    ).toBeUndefined();
    expect(screen.getByText(/Dados disponíveis por/)).toBeTruthy();
    Object.defineProperty(document, "visibilityState", {
      configurable: true,
      value: "hidden",
    });
    fireEvent(document, new Event("visibilitychange"));
    await waitFor(() =>
      expect(screen.queryByText(DEMO_DISPLAY.number)).toBeNull(),
    );
    expect(
      document.querySelector(".credit-card-flipper.is-flipped"),
    ).toBeNull();
  });
  it("recognizes a fresh, unexpired server access window even before the countdown effect runs", () => {
    const now = Date.parse("2027-01-01T12:00:00Z");
    const fresh = {
      expiresAt: new Date(now + 300_000).toISOString(),
      remainingSeconds: 300,
    };
    expect(shouldAttemptRecentCardRead(0, fresh, now)).toBe(true);
    expect(shouldAttemptRecentCardRead(0, fresh, now + 300_000)).toBe(false);
    expect(
      shouldAttemptRecentCardRead(0, { ...fresh, remainingSeconds: 0 }, now),
    ).toBe(false);
    expect(
      shouldAttemptRecentCardRead(0, { ...fresh, expiresAt: "invalid" }, now),
    ).toBe(false);
    expect(
      shouldAttemptRecentCardRead(
        0,
        { expiresAt: null, remainingSeconds: 300 },
        now,
      ),
    ).toBe(false);
    expect(shouldAttemptRecentCardRead(0, undefined, now)).toBe(false);
  });

  it("asks for a fresh PIN when the server revokes a recent read, even if the countdown is active", async () => {
    accessExpiry = Date.now() + 300_000;
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={vi.fn()} />,
    );
    const eye = await screen.findByRole("button", {
      name: "Mostrar dados do cartão",
    });
    // Local UI still has a valid-looking server status, but the actual access has expired/revoked.
    accessExpiry = 0;
    fireEvent.click(eye);
    expect(await screen.findByLabelText("PIN de movimentação")).toBeTruthy();
    expect(screen.queryByText(DEMO_DISPLAY.number)).toBeNull();
    expect(calls("/credit/card/details")).toHaveLength(1);
    expect(
      calls("/credit/card/details")[0][1].headers["X-Nimbo-Authorization"],
    ).toBeUndefined();
  });

  it("allows direct view after issuing, clears details at expiry, then requires a new PIN", async () => {
    vi.useFakeTimers({ toFake: ["Date", "setInterval", "clearInterval"] });
    currentCard = {
      ...card,
      issued: false,
      availableLimitCents: null,
      usedLimitCents: null,
      maskedNumber: null,
    };
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={vi.fn()} />,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Emitir cartão" }),
    );
    await confirm("Emitir cartão");
    fireEvent.click(
      await screen.findByRole("button", { name: "Mostrar dados do cartão" }),
    );
    expect(await screen.findByText(DEMO_DISPLAY.number)).toBeTruthy();
    expect(calls("/security/authorizations")).toHaveLength(1);
    expect(
      calls("/credit/card/details")[0][1].headers["X-Nimbo-Authorization"],
    ).toBeUndefined();
    act(() => vi.advanceTimersByTime(300_001));
    expect(screen.queryByText(DEMO_DISPLAY.number)).toBeNull();
    fireEvent.click(
      screen.getByRole("button", { name: "Mostrar dados do cartão" }),
    );
    expect(await screen.findByLabelText("PIN de movimentação")).toBeTruthy();
    expect(calls("/security/authorizations")).toHaveLength(1);
  });
  it("forces a fresh confirmation when the card is locked even within the recent-view window", async () => {
    accessExpiry = Date.now() + 300_000;
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={vi.fn()} />,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Bloquear cartão" }),
    );
    expect(await screen.findByLabelText("PIN de movimentação")).toBeTruthy();
    expect(calls("/credit/card/lock")).toHaveLength(0);
  });
  it("draws varied purchases with a natural story, respects the credit limit and per-merchant installments, then confirms the exact item", async () => {
    const settled = vi.fn();
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={settled} />,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Simular compra" }),
    );
    expect(
      await screen.findByText("Você saiu para tomar café com uma amiga."),
    ).toBeTruthy();
    expect(screen.getByText("R$ 47,90")).toBeTruthy();
    expect(screen.getByText("1x no crédito")).toBeTruthy();
    const dialog = screen.getByRole("dialog", {
      name: "Uma compra do dia a dia",
    });
    expect(within(dialog).getAllByRole("button")).toHaveLength(2);
    expect(calls("/credit/card/purchases")).toHaveLength(0);
    fireEvent.click(within(dialog).getByRole("button", { name: "Não está" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(calls("/credit/card/purchases")).toHaveLength(0);
    fireEvent.click(screen.getByRole("button", { name: "Simular compra" }));
    expect(await screen.findByText("Camisa para entrevista")).toBeTruthy();
    expect(screen.queryByText("Pacote de férias")).toBeNull();
    expect(screen.getByText("2x de R$ 84,95 sem juros")).toBeTruthy();
    fireEvent.click(
      screen.getByRole("button", { name: /Em quantas parcelas/ }),
    );
    expect(screen.getAllByRole("option")).toHaveLength(3);
    fireEvent.click(
      screen.getByRole("option", { name: /3x de até R\$\s56,64 sem juros/ }),
    );
    fireEvent.click(
      screen.getByRole("button", { name: "Está no meu orçamento" }),
    );
    expect(calls("/credit/card/purchases")).toHaveLength(0);
    await confirm("Confirmar compra");
    expect(await screen.findByText("Compra simulada aprovada!")).toBeTruthy();
    const intent = JSON.parse(
      calls("/security/authorizations")[0][1].body,
    ).operation;
    expect(intent).toEqual({
      type: "CARD_PURCHASE",
      amountCents: 16990,
      description: "Loja Casual",
      installments: 3,
      toAccountId: "c3",
    });
    expect(JSON.parse(calls("/credit/card/purchases")[0][1].body)).toEqual({
      amountCents: 16990,
      merchant: "Loja Casual",
      installments: 3,
      catalogId: "c3",
    });
    expect(settled).toHaveBeenCalledOnce();
  });
  it("accepts another catalog purchase without asking for PIN inside the fixed window", async () => {
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={vi.fn()} />,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Simular compra" }),
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Está no meu orçamento" }),
    );
    await confirm("Confirmar compra");
    await screen.findByText("Compra simulada aprovada!");
    fireEvent.click(
      await screen.findByRole("button", { name: "Simular compra" }),
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Está no meu orçamento" }),
    );
    await screen.findByText("Compra simulada aprovada!");
    expect(screen.queryByLabelText("PIN de movimentação")).toBeNull();
    expect(calls("/security/authorizations")).toHaveLength(1);
    expect(calls("/security/purchase-authorizations")).toHaveLength(2);
    expect(calls("/credit/card/purchases")).toHaveLength(2);
    expect(
      calls("/credit/card/purchases")[1][1].headers["X-Nimbo-Authorization"],
    ).toBe("recent-use-token");
    recentPurchaseExpiry = 0;
    fireEvent.click(
      await screen.findByRole("button", { name: "Simular compra" }),
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Está no meu orçamento" }),
    );
    expect(await screen.findByLabelText("PIN de movimentação")).toBeTruthy();
    expect(calls("/credit/card/purchases")).toHaveLength(2);
  });
  it("shows no card purchase when no catalog item fits the remaining limit", async () => {
    currentCard = { ...card, availableLimitCents: 100 };
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={vi.fn()} />,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Simular compra" }),
    );
    expect(
      await screen.findByText("Nenhuma compra cabe no seu limite disponível."),
    ).toBeTruthy();
    expect(
      screen.queryByRole("button", { name: "Está no meu orçamento" }),
    ).toBeNull();
    expect(calls("/credit/card/purchases")).toHaveLength(0);
  });

  it("pays a partial invoice with exact authorization, settled callback, and refreshed limit", async () => {
    const settled = vi.fn();
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={settled} />,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Pagar fatura" }),
    );
    fireEvent.change(screen.getByLabelText("Valor do pagamento"), {
      target: { value: "20,00" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Revisar pagamento" }));
    await confirm("Pagar fatura");
    expect(
      await screen.findByText("Pagamento de fatura concluído!"),
    ).toBeTruthy();
    expect(settled).toHaveBeenCalledOnce();
    expect(
      JSON.parse(calls("/security/authorizations")[0][1].body).operation,
    ).toEqual({
      type: "CARD_PAYMENT",
      amountCents: 2000,
      description: "2027-02",
    });
    const req = calls("/credit/card/invoices/2027-02/payments")[0][1];
    expect(JSON.parse(req.body)).toEqual({ amountCents: 2000 });
    expect(req.headers["Idempotency-Key"]).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => expect(screen.getByText("R$ 1.400,00")).toBeTruthy());
  });
  it("offers every term 3–24, obtains a quote, contracts only after PIN, and shows the happy receipt", async () => {
    const settled = vi.fn();
    render(
      <LoanScreen
        accountId={ID}
        onBack={vi.fn()}
        onSettled={settled}
        onScore={vi.fn()}
      />,
    );
    const term = await screen.findByRole("button", {
      name: /Em quantas parcelas/,
    });
    fireEvent.click(term);
    expect(screen.getAllByRole("option")).toHaveLength(22);
    fireEvent.click(screen.getByRole("option", { name: "24 parcelas" }));
    fireEvent.change(screen.getByLabelText("Quanto você precisa?"), {
      target: { value: "400,00" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Simular empréstimo" }));
    await screen.findByRole("button", { name: "Contratar empréstimo" });
    expect(JSON.parse(calls("/credit/loans/quote")[0][1].body)).toEqual({
      principalCents: 40000,
      months: 24,
    });
    expect(screen.getByText("R$ 566,88")).toBeTruthy();
    fireEvent.click(
      screen.getByRole("button", { name: "Contratar empréstimo" }),
    );
    expect(
      calls("/credit/loans").filter(([, init]) => init?.method === "POST"),
    ).toHaveLength(0);
    await confirm("Confirmar contratação");
    expect(await screen.findByText("Dinheiro na conta!")).toBeTruthy();
    expect(document.querySelector(".mascot--happy")).not.toBeNull();
    expect(settled).toHaveBeenCalledOnce();
    expect(
      JSON.parse(calls("/security/authorizations")[0][1].body).operation,
    ).toEqual({
      type: "LOAN_CONTRACT",
      amountCents: 40000,
      toAccountId: "quote-id",
    });
    fireEvent.click(
      screen.getByRole("button", { name: "Ver meus empréstimos" }),
    );
    expect(
      await screen.findByRole("button", { name: "Pagar parcela 1" }),
    ).toBeTruthy();
  });
  it("displays every risk tier with the corresponding mascot and exact score", async () => {
    for (const [value, mood] of [
      [549, "sad"],
      [550, "calm"],
      [749, "calm"],
      [750, "happy"],
    ] as const) {
      expect(scoreAppearance(value).mood).toBe(mood);
    }
    score = 810;
    render(<ScoreScreen accountId={ID} onBack={vi.fn()} />);
    const meter = await screen.findByRole("meter", { name: "Nimbo Score" });
    expect(meter.getAttribute("aria-valuenow")).toBe("810");
    expect(screen.getByText("Ótimo")).toBeTruthy();
    expect(
      document.querySelector(".score-mascot.mascot--happy"),
    ).not.toBeNull();
    expect(screen.getByText("Parcela máxima")).toBeTruthy();
    expect(
      within(
        screen.getByRole("heading", { name: "O que influencia seu score" })
          .parentElement!.parentElement!,
      ).getByText("Pagamentos em dia"),
    ).toBeTruthy();
  });
  it("waits for a successful refresh before offering to acknowledge a pending credit operation", async () => {
    fetchMock.mockRejectedValueOnce(new Error("Response lost"));
    await expect(
      makeCardPurchase(ID, 1234, "Teste", 1, "token-one"),
    ).rejects.toMatchObject({ uncertain: true });
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={vi.fn()} />,
    );
    await screen.findByRole("button", { name: "Simular compra" });

    let finish!: (value: Response) => void;
    fetchMock.mockImplementationOnce(
      () =>
        new Promise<Response>((resolve) => {
          finish = resolve;
        }),
    );
    fireEvent.click(
      screen.getByRole("button", { name: "Atualizar e conferir" }),
    );
    expect(
      (
        screen.getByRole("button", {
          name: "Atualizando…",
        }) as HTMLButtonElement
      ).disabled,
    ).toBe(true);
    expect(
      screen.queryByRole("button", { name: "Já conferi, continuar" }),
    ).toBeNull();
    expect(hasPendingCredit(ID)).toBe(true);

    await act(async () => finish(response(currentCard)));
    fireEvent.click(
      await screen.findByRole("button", { name: "Já conferi, continuar" }),
    );
    expect(hasPendingCredit(ID)).toBe(false);
    expect(screen.queryByText("Operação com resultado pendente")).toBeNull();
  });

  it("keeps a pending credit operation blocked after a failed refresh and allows a successful retry", async () => {
    fetchMock.mockRejectedValueOnce(new Error("Response lost"));
    await expect(
      makeCardPurchase(ID, 1234, "Teste", 1, "token-one"),
    ).rejects.toMatchObject({ uncertain: true });
    render(
      <CreditCardScreen accountId={ID} onBack={vi.fn()} onSettled={vi.fn()} />,
    );
    await screen.findByRole("button", { name: "Simular compra" });

    fetchMock.mockRejectedValueOnce(new Error("Refresh lost"));
    fireEvent.click(
      screen.getByRole("button", { name: "Atualizar e conferir" }),
    );
    expect(
      await screen.findByText(
        "Não foi possível atualizar os dados de crédito. Tente novamente antes de continuar.",
      ),
    ).toBeTruthy();
    expect(
      screen.queryByRole("button", { name: "Já conferi, continuar" }),
    ).toBeNull();
    expect(hasPendingCredit(ID)).toBe(true);

    fireEvent.click(
      screen.getByRole("button", { name: "Atualizar e conferir" }),
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Já conferi, continuar" }),
    );
    expect(hasPendingCredit(ID)).toBe(false);
  });

  it("reuses the same idempotency key for an uncertain purchase and blocks a different mutation before it reaches the server", async () => {
    const original = fetchMock.getMockImplementation()!;
    let firstKey = "";
    fetchMock.mockImplementationOnce(
      async (_path: string, init?: RequestInit) => {
        firstKey = (init?.headers as Record<string, string>)["Idempotency-Key"];
        throw new Error("Response lost");
      },
    );
    await expect(
      makeCardPurchase(ID, 1234, "Teste", 1, "token-one"),
    ).rejects.toMatchObject({ uncertain: true });
    expect(hasPendingCredit(ID)).toBe(true);
    const local = Object.values(localStorage).join(" ");
    expect(local).not.toContain("Teste");
    expect(local).not.toContain("token-one");
    expect(local).not.toContain("1234");
    await expect(
      makeCardPurchase(ID, 1235, "Teste", 1, "token-two"),
    ).rejects.toMatchObject({ uncertain: true });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    fetchMock.mockImplementation(original);
    await makeCardPurchase(ID, 1234, "Teste", 1, "token-three");
    expect(
      calls("/credit/card/purchases")[1][1].headers["Idempotency-Key"],
    ).toBe(firstKey);
    expect(hasPendingCredit(ID)).toBe(false);
  });
});
