// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { CardAnticipation } from "./CardAnticipation";
import { forgetCsrf, type AnticipationQuote } from "../api";
import type { CreditAction } from "./CreditFlow";
import { withCsrf } from "../testing/csrf";

const id = "11111111-1111-4111-8111-111111111111";
const base = "/api/accounts/" + id + "/credit/card/anticipation";
const quote: AnticipationQuote = {
  quoteId: "22222222-2222-4222-8222-222222222222",
  installments: 2,
  nominalCents: 5000,
  discountCents: 120,
  amountCents: 4880,
  expiresAt: "2099-01-01T00:00:00Z",
  simulated: true,
  lines: [
    {
      purchaseId: "p1",
      installmentNumber: 4,
      installments: 4,
      merchant: "Loja",
      itemName: "Camisa",
      month: "2027-04",
      nominalCents: 2000,
      discountCents: 60,
      amountCents: 1940,
    },
    {
      purchaseId: "p1",
      installmentNumber: 3,
      installments: 4,
      merchant: "Loja",
      itemName: "Camisa",
      month: "2027-03",
      nominalCents: 3000,
      discountCents: 60,
      amountCents: 2940,
    },
  ],
};
const respond = (body: unknown) =>
  new Response(JSON.stringify(body), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  });
afterEach(() => {
  cleanup();
  forgetCsrf();
  localStorage.clear();
  vi.unstubAllGlobals();
});

it("quotes farthest installments, shows exact discount, and only pays after dedicated authorization", async () => {
  const fetchMock = vi.fn(async (path: string, init?: RequestInit) => {
    if (path === base)
      return respond({
        availableInstallments: 3,
        maxInstallments: 3,
        discountRateBps: 100,
      });
    if (path === base + "/quote") {
      expect(JSON.parse(init?.body as string)).toEqual({ installments: 2 });
      return respond(quote);
    }
    if (path === base + "/payments") {
      expect(JSON.parse(init?.body as string)).toEqual({
        quoteId: quote.quoteId,
        amountCents: 4880,
      });
      expect(
        (init?.headers as Record<string, string>)["X-Nimbo-Authorization"],
      ).toBe("anticipation-pin");
      expect(
        (init?.headers as Record<string, string>)["Idempotency-Key"],
      ).toBeTruthy();
      return respond(quote);
    }
    throw Error(path);
  });
  vi.stubGlobal("fetch", withCsrf(fetchMock));
  const onReview = vi.fn<(action: CreditAction) => void>();
  const onSettled = vi.fn();
  render(
    <CardAnticipation
      accountId={id}
      onReview={onReview}
      onSettled={onSettled}
    />,
  );
  fireEvent.click(screen.getByRole("button", { name: "Simular antecipação" }));
  fireEvent.click(
    await screen.findByRole("button", { name: /Quantas parcelas/ }),
  );
  fireEvent.click(screen.getByRole("option", { name: "2 parcelas" }));
  fireEvent.click(screen.getByRole("button", { name: "Calcular desconto" }));
  const confirm = await screen.findByRole("button", {
    name: "Antecipar com desconto",
  });
  expect(screen.getByText("R$ 48,80")).toBeTruthy();
  expect(screen.getByText("R$ 50,00")).toBeTruthy();
  expect(screen.getByText("R$ 1,20")).toBeTruthy();
  expect(screen.getByText(/Parcela 4\/4/)).toBeTruthy();
  expect(screen.getByText(/Parcela 3\/4/)).toBeTruthy();
  expect(
    fetchMock.mock.calls.some(([path]) => path.endsWith("/payments")),
  ).toBe(false);
  fireEvent.click(confirm);
  const action = onReview.mock.calls[0][0];
  expect(action.operation).toEqual({
    type: "CARD_ANTICIPATION",
    amountCents: 4880,
    toAccountId: quote.quoteId,
  });
  expect(
    fetchMock.mock.calls.some(([path]) => path.endsWith("/payments")),
  ).toBe(false);
  await action.run("anticipation-pin");
  expect(onSettled).toHaveBeenCalledWith(expect.stringContaining("1,20"));
});

it("offers no payment when no eligible future installment remains", async () => {
  vi.stubGlobal(
    "fetch",
    withCsrf(
      vi.fn(async () =>
        respond({
          availableInstallments: 0,
          maxInstallments: 0,
          discountRateBps: 100,
        }),
      ),
    ),
  );
  render(
    <CardAnticipation accountId={id} onReview={vi.fn()} onSettled={vi.fn()} />,
  );
  fireEvent.click(screen.getByRole("button", { name: "Simular antecipação" }));
  expect(
    await screen.findByText("Você não possui parcelas futuras para antecipar."),
  ).toBeTruthy();
  expect(
    screen.queryByRole("button", { name: "Calcular desconto" }),
  ).toBeNull();
});
