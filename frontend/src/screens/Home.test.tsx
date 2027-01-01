// @vitest-environment jsdom
import {
  cleanup,
  fireEvent,
  render,
  screen,
  within,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Statement } from "../api";
import { Home } from "./Home";
import { withCsrf } from "../testing/csrf";

const ID = "11111111-1111-4111-8111-111111111111";
const fetchMock = vi.fn();

const statement = (
  balanceCents: number,
  transactions: Statement["transactions"] = [],
): Statement => ({
  accountId: ID,
  holderName: "Lia Cirro",
  balanceCents,
  transactions,
});

function setup(
  overrides: Partial<
    Pick<Parameters<typeof Home>[0], "statement" | "guestExpiresAt">
  > = {},
) {
  const onNavigate = vi.fn();
  const onRefresh = vi.fn();
  const props = {
    accountId: ID,
    statement: statement(123456),
    error: null,
    loading: false,
    updatedAt: new Date(2026, 11, 23, 13, 45),
    onRefresh,
    onNavigate,
    onProfile: vi.fn(),
    ...overrides,
  };
  const view = render(<Home {...props} />);
  return { ...props, onNavigate, onRefresh, ...view };
}

beforeEach(() => {
  localStorage.clear();
  vi.stubGlobal("fetch", withCsrf(fetchMock));
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  fetchMock.mockReset();
});

describe("Home", () => {
  it("identifica a sessão temporária sem confundir com a conta normal", () => {
    setup({ guestExpiresAt: "2026-12-23T14:00:00Z" });
    expect(screen.getByText(/Temporária · até/)).toBeTruthy();
    expect(screen.queryByText("Conta de teste")).toBeNull();
  });

  it("saúda o titular e mostra Pix, Transferir e Receber, sem crédito manual", () => {
    const { onNavigate } = setup();
    expect(screen.getByRole("heading", { name: "Olá, Lia" })).toBeTruthy();
    expect(screen.getByText("Conta de teste")).toBeTruthy();

    const actions = screen.getByRole("navigation", { name: "Operações" });
    const labels = within(actions)
      .getAllByRole("button")
      .map((b) => b.textContent);
    expect(labels).toEqual(["Pix", "Transferir", "Receber"]);
    expect(actions.textContent).not.toMatch(/Sacar|Saque/);

    for (const label of labels)
      fireEvent.click(within(actions).getByRole("button", { name: label! }));
    expect(onNavigate.mock.calls.map(([t]) => t)).toEqual([
      "pix",
      "transfer",
      "receive",
    ]);
    // Navegar não faz nenhuma operação: a Home não chama a API sozinha.
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("oculta e mostra o saldo e lembra a preferência", () => {
    setup();
    expect(screen.getByText("R$ 1.234,56")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Ocultar saldo" }));
    expect(screen.queryByText("R$ 1.234,56")).toBeNull();
    expect(screen.getByLabelText("Saldo oculto")).toBeTruthy();
    expect(
      screen
        .getByRole("button", { name: "Mostrar saldo" })
        .getAttribute("aria-pressed"),
    ).toBe("true");
    expect(localStorage.getItem("nimbo.hideBalance")).toBe("1");

    cleanup();
    setup();
    expect(screen.getByLabelText("Saldo oculto")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Mostrar saldo" }));
    expect(screen.getByText("R$ 1.234,56")).toBeTruthy();
    expect(localStorage.getItem("nimbo.hideBalance")).toBeNull();
  });

  it("atualiza sem esconder o saldo atual e deixa o ID apenas no perfil", () => {
    const { onRefresh, rerender, ...props } = setup();
    expect(screen.getByText("13:45")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Atualizar saldo" }));
    expect(onRefresh).toHaveBeenCalledOnce();
    rerender(<Home {...props} onRefresh={onRefresh} loading />);
    expect(screen.getByText("R$ 1.234,56")).toBeTruthy();
    expect(
      (
        screen.getByRole("button", {
          name: "Atualizar saldo",
        }) as HTMLButtonElement
      ).disabled,
    ).toBe(true);

    expect(screen.queryByRole("button", { name: /Copiar ID/ })).toBeNull();
    expect(document.body.textContent).not.toContain(ID);
    fireEvent.click(screen.getByRole("button", { name: "Abrir perfil" }));
    expect(props.onProfile).toHaveBeenCalledOnce();
  });

  it("opens credit and reserve products", () => {
    const { onNavigate } = setup();
    const products = screen.getByRole("region", { name: "Para você" });
    fireEvent.click(
      within(products).getByRole("button", { name: /Cartão de crédito/ }),
    );
    fireEvent.click(
      within(products).getByRole("button", { name: /Empréstimo/ }),
    );
    fireEvent.click(
      within(products).getByRole("button", { name: /Nimbo Score/ }),
    );
    fireEvent.click(
      within(products).getByRole("button", { name: /Nimbo Reserva/ }),
    );
    expect(onNavigate.mock.calls.map(([target]) => target)).toEqual([
      "credit-card",
      "loan",
      "score",
      "reserve",
    ]);
    expect(screen.queryByText("Em breve")).toBeNull();
  });

  it("sem movimentações, mostra o mascote e um atalho para receber Pix", () => {
    const { onNavigate } = setup({ statement: statement(0) });
    const recent = screen.getByRole("region", {
      name: "Últimas movimentações",
    });
    expect(recent.querySelector(".mascot--calm")).toBeTruthy();
    fireEvent.click(
      within(recent).getByRole("button", { name: "Receber Pix" }),
    );
    expect(onNavigate).toHaveBeenCalledWith("receive");
  });

  it("lista as quatro movimentações mais recentes", () => {
    const tx = (n: number) => ({
      transactionId: `t${n}`,
      type: "DEPOSIT" as const,
      amountCents: n * 100,
      balanceAfterCents: n * 100,
      counterpartyAccountId: null,
      timestamp: `2026-12-23T1${n}:00:00Z`,
    });
    setup({ statement: statement(500, [1, 2, 3, 4, 5].map(tx)) });
    const recent = screen.getByRole("region", {
      name: "Últimas movimentações",
    });
    expect(within(recent).getAllByRole("listitem")).toHaveLength(4);
    expect(within(recent).queryByText("+ R$ 1,00")).toBeNull();
    expect(within(recent).getByText("+ R$ 5,00")).toBeTruthy();
  });

  it("mostra o saldo inicial como entrada de abertura, sem criar ação de crédito manual", () => {
    setup({
      statement: statement(50000, [
        {
          transactionId: "initial",
          type: "INITIAL_BALANCE",
          amountCents: 50000,
          balanceAfterCents: 50000,
          counterpartyAccountId: null,
          timestamp: "2026-12-28T21:00:00Z",
        },
      ]),
    });
    expect(screen.getByText("Saldo inicial")).toBeTruthy();
    expect(screen.getByText("+ R$ 500,00")).toBeTruthy();
    expect(
      screen.queryByRole("button", { name: "Crédito de teste" }),
    ).toBeNull();
  });

  it("oculta apenas o saldo da conta, mantendo os valores das movimentações visíveis", () => {
    const tx = {
      transactionId: "ocultar",
      type: "DEPOSIT" as const,
      amountCents: 98765,
      balanceAfterCents: 123456,
      counterpartyAccountId: null,
      timestamp: "2026-12-23T13:00:00Z",
    };
    const props = { statement: statement(123456, [tx]) };
    setup(props);
    fireEvent.click(screen.getByRole("button", { name: "Ocultar saldo" }));
    expect(screen.getByText("+ R$ 987,65")).toBeTruthy();
    expect(screen.queryByText("R$ 1.234,56")).toBeNull();
    cleanup();
    setup(props);
    expect(screen.getByLabelText("Saldo oculto")).toBeTruthy();
    expect(screen.getByText("+ R$ 987,65")).toBeTruthy();
  });

  it("sem extrato carregado, as ações ficam desativadas", () => {
    setup({ statement: null });
    expect(screen.getByLabelText("Carregando saldo")).toBeTruthy();
    expect(screen.getByText("Carregando movimentações…")).toBeTruthy();
    for (const b of within(
      screen.getByRole("navigation", { name: "Operações" }),
    ).getAllByRole("button")) {
      expect((b as HTMLButtonElement).disabled).toBe(true);
    }
  });
});
