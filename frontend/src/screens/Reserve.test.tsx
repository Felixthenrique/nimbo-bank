// @vitest-environment jsdom
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  forgetCsrf,
  hasPendingReserve,
  saveReserve,
  redeemReserve,
  checkPendingReserve,
  type Transaction,
} from "../api";
import { ReserveScreen } from "./Reserve";
import { withCsrf } from "../testing/csrf";

const ID = "11111111-1111-4111-8111-111111111111";
const BASE = "/api/accounts/" + ID;
let available = 10000;
let reserved = 0;
let failure = false;
let last: Transaction | null = null;
let fetchMock: ReturnType<typeof vi.fn>;
const response = (data: unknown, status = 200) =>
  new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json" },
  });

beforeEach(() => {
  localStorage.clear();
  forgetCsrf();
  available = 10000;
  reserved = 0;
  failure = false;
  last = null;
  fetchMock = vi.fn(async (path: string, init?: RequestInit) => {
    if (path === BASE + "/reserve")
      return response({ availableCents: available, reservedCents: reserved });
    if (path === BASE + "/security")
      return response({
        pinConfigured: true,
        pinLocked: false,
        remainingAttempts: 5,
        retryAfterSeconds: null,
        device: { enabled: false, rpId: "localhost", credentials: [] },
      });
    if (path === BASE + "/security/authorizations")
      return response(
        {
          token: "reserve-token",
          expiresAt: "2099-01-01T00:00:00Z",
          method: "PIN",
        },
        201,
      );
    if (path.startsWith(BASE + "/movements/"))
      return response({
        status: last ? "COMPLETED" : "UNCONFIRMED",
        receipt: last,
      });
    if (
      path === BASE + "/reserve/saves" ||
      path === BASE + "/reserve/redemptions"
    ) {
      const save = path.endsWith("saves"),
        amount = JSON.parse(String(init?.body)).amountCents;
      available += save ? -amount : amount;
      reserved += save ? amount : -amount;
      last = {
        transactionId: "reserve-tx",
        type: save ? "RESERVE_SAVE" : "RESERVE_REDEEM",
        amountCents: amount,
        balanceAfterCents: available,
        counterpartyAccountId: null,
        timestamp: "2026-12-31T15:00:00Z",
      };
      if (failure) throw new Error("network interrupted after commit");
      return response(last);
    }
    throw new Error("Unexpected request: " + path);
  });
  vi.stubGlobal("fetch", withCsrf(fetchMock));
});
afterEach(() => {
  cleanup();
  forgetCsrf();
  vi.unstubAllGlobals();
  localStorage.clear();
});

describe("Nimbo Reserva", () => {
  it("guards and redeems only after exact PIN confirmation and shows the receipt", async () => {
    const settled = vi.fn();
    render(
      <ReserveScreen accountId={ID} onBack={vi.fn()} onSettled={settled} />,
    );
    expect(await screen.findByText("R$ 0,00")).toBeTruthy();
    expect(
      (screen.getByRole("button", { name: "Resgatar" }) as HTMLButtonElement)
        .disabled,
    ).toBe(true);
    fireEvent.click(screen.getByRole("button", { name: "Guardar" }));
    fireEvent.change(screen.getByPlaceholderText("0,00"), {
      target: { value: "150,00" },
    });
    expect(
      (screen.getByRole("button", { name: "Continuar" }) as HTMLButtonElement)
        .disabled,
    ).toBe(true);
    fireEvent.change(screen.getByPlaceholderText("0,00"), {
      target: { value: "40,00" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Continuar" }));
    expect(
      fetchMock.mock.calls.filter(([url]) => url.endsWith("/reserve/saves")),
    ).toHaveLength(0);
    fireEvent.change(await screen.findByLabelText("PIN de movimentação"), {
      target: { value: "246810" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Confirmar reserva" }));
    expect(
      await screen.findByText("Guardado no Nimbo Reserva", { selector: "h2" }),
    ).toBeTruthy();
    expect(settled).toHaveBeenCalledOnce();
    const req = fetchMock.mock.calls.find(([url]) =>
      url.endsWith("/security/authorizations"),
    )![1];
    expect(JSON.parse(String(req.body)).operation).toEqual({
      type: "RESERVE_SAVE",
      amountCents: 4000,
    });
    expect(
      fetchMock.mock.calls.find(([url]) => url.endsWith("/reserve/saves"))![1]
        .headers["X-Nimbo-Authorization"],
    ).toBe("reserve-token");
    fireEvent.click(screen.getByRole("button", { name: "Voltar" }));
    await waitFor(() => expect(screen.getByText("R$ 40,00")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Resgatar" }));
    fireEvent.change(screen.getByPlaceholderText("0,00"), {
      target: { value: "10,00" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Continuar" }));
    fireEvent.change(await screen.findByLabelText("PIN de movimentação"), {
      target: { value: "246810" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Confirmar resgate" }));
    expect(
      await screen.findByText("Resgate do Nimbo Reserva", { selector: "h2" }),
    ).toBeTruthy();
    expect(settled).toHaveBeenCalledTimes(2);
    expect(available + reserved).toBe(10000);
  });

  it("recovers an uncertain committed reserve operation and blocks different mutations", async () => {
    failure = true;
    // The mock executes the mutation and then loses the network response.
    await expect(saveReserve(ID, 1000, "one-time-token")).rejects.toMatchObject(
      { uncertain: true },
    );
    expect(hasPendingReserve(ID)).toBe(true);
    expect(localStorage.getItem("nimbo.pendingReserve." + ID)).toMatch(
      /^nimbo[.]pendingMovement[.]/,
    );
    await expect(redeemReserve(ID, 100, "other-token")).rejects.toMatchObject({
      uncertain: true,
    });
    expect(reserved).toBe(1000);
    expect(await checkPendingReserve(ID)).toMatchObject({
      transactionId: "reserve-tx",
      amountCents: 1000,
    });
    expect(hasPendingReserve(ID)).toBe(false);
  });
});
