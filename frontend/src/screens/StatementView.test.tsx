// @vitest-environment jsdom
import {
  cleanup,
  fireEvent,
  render,
  screen,
  within,
  waitFor,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getStatementPage, type Statement, type Transaction } from "../api";
import { filterTransactions, toDateInput } from "../history";

vi.mock("../api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../api")>()),
  getStatementPage: vi.fn(),
}));
import { StatementView } from "./StatementView";

beforeEach(() => localStorage.clear());
afterEach(cleanup);

const now = new Date();
const daysAgo = (n: number, hour = 12) =>
  new Date(
    now.getFullYear(),
    now.getMonth(),
    now.getDate() - n,
    hour,
  ).toISOString();

function tx(
  id: string,
  timestamp: string,
  extra: Partial<Transaction> = {},
): Transaction {
  return {
    transactionId: id,
    type: "DEPOSIT",
    amountCents: 1000,
    balanceAfterCents: 1000,
    counterpartyAccountId: null,
    timestamp,
    ...extra,
  };
}

const statement: Statement = {
  accountId: "11111111-1111-4111-8111-111111111111",
  holderName: "Lia Cirro",
  balanceCents: 3000,
  transactions: [
    tx("a", daysAgo(40)),
    tx("b", daysAgo(3), {
      type: "TRANSFER_OUT",
      counterpartyName: "Tomás Cúmulo",
      pixKeyType: "EMAIL",
      pixKey: "tomas@nimbo.test",
      description: "Almoço de sexta",
    }),
    tx("c", daysAgo(0), {
      type: "TRANSFER_IN",
      counterpartyName: "Íris Garoa",
      pixKeyType: "CPF",
      pixKey: "12345678909",
    }),
  ],
};

async function settled() {
  await waitFor(() =>
    expect(screen.queryByText("Consultando extrato…")).toBeNull(),
  );
}

async function setup(s: Statement = statement) {
  vi.mocked(getStatementPage).mockImplementation(async (_id, options = {}) => {
    const filtered = filterTransactions(s.transactions, {
      start: options.from ? toDateInput(new Date(options.from)) : "",
      end: options.until
        ? toDateInput(new Date(new Date(options.until).getTime() - 1))
        : "",
      query: options.q ?? "",
    });
    const end = options.before
      ? filtered.findIndex((t) => t.transactionId === options.before)
      : filtered.length;
    const start = Math.max(0, end - (options.limit ?? 50));
    const transactions = filtered.slice(start, end);
    return {
      ...s,
      transactions,
      nextCursor: start > 0 ? transactions[0].transactionId : null,
    };
  });
  render(
    <StatementView
      accountId={s.accountId}
      statement={s}
      error={null}
      loading={false}
      onRefresh={vi.fn()}
      onBack={vi.fn()}
    />,
  );
  await settled();
}

const searchFor = async (q: string) => {
  fireEvent.change(screen.getByLabelText("Buscar no extrato"), {
    target: { value: q },
  });
  await settled();
};
const preset = async (name: string) => {
  fireEvent.click(screen.getByRole("button", { name }));
  await settled();
};
const rows = () => screen.queryAllByRole("listitem");

describe("Extrato com filtros", () => {
  it("oculta o saldo atual sem ocultar os valores de cada lançamento", async () => {
    localStorage.setItem("nimbo.hideBalance", "1");
    await setup();
    expect(screen.queryByText("R$ 30,00")).toBeNull();
    expect(screen.getAllByRole("button", { name: /R\$\s10,00/ })).toHaveLength(
      3,
    );
    fireEvent.click(screen.getByRole("button", { name: "Mostrar saldo" }));
    expect(screen.getByText("R$ 30,00")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Ocultar saldo" }));
    cleanup();
    await setup();
    expect(screen.getByLabelText("Saldo oculto")).toBeTruthy();
    expect(screen.getAllByRole("button", { name: /R\$\s10,00/ })).toHaveLength(
      3,
    );
  });

  it("mostra nomes e descrições vindos da API", async () => {
    await setup();
    expect(rows()).toHaveLength(3);
    expect(screen.getByText(/para Tomás Cúmulo/)).toBeTruthy();
    expect(screen.getByText(/de Íris Garoa/)).toBeTruthy();
    expect(screen.getByText("Almoço de sexta")).toBeTruthy();
    expect(screen.getByText("Pix enviado")).toBeTruthy();
    expect(screen.getByText("Crédito de teste")).toBeTruthy();
  });

  it("busca sem diferenciar acentos e maiúsculas", async () => {
    await setup();
    await searchFor("IRIS");
    expect(rows()).toHaveLength(1);
    expect(screen.getByText(/de Íris Garoa/)).toBeTruthy();
    await searchFor("almoco");
    expect(rows()).toHaveLength(1);
    expect(screen.getByText("1 lançamento encontrado")).toBeTruthy();
  });

  it("filtra por atalho de período e combina com a busca", async () => {
    await setup();
    await preset("Hoje");
    expect(rows()).toHaveLength(1);
    await preset("7 dias");
    expect(rows()).toHaveLength(2);
    await searchFor("tomas");
    expect(rows()).toHaveLength(1);
    await preset("Tudo");
    await searchFor("");
    expect(rows()).toHaveLength(3);
  });

  it("período personalizado com datas locais e validação", async () => {
    await setup();
    await preset("Período");
    const from = screen.getByLabelText("De");
    const to = screen.getByLabelText("Até");
    fireEvent.change(from, {
      target: { value: toDateInput(new Date(daysAgo(3))) },
    });
    fireEvent.change(to, {
      target: { value: toDateInput(new Date(daysAgo(3))) },
    });
    await settled();
    expect(rows()).toHaveLength(1);

    fireEvent.change(from, {
      target: { value: toDateInput(new Date(daysAgo(0))) },
    });
    expect(screen.getByRole("alert").textContent).toMatch(/anterior ou igual/);
    expect(rows()).toHaveLength(0);
  });

  it("estado sem resultados permite limpar os filtros", async () => {
    await setup();
    await searchFor("nada parecido");
    const empty = screen.getByText(
      "Nenhum lançamento encontrado com esses filtros.",
    ).parentElement!;
    fireEvent.click(
      within(empty).getByRole("button", { name: "Limpar filtros" }),
    );
    await settled();
    expect(rows()).toHaveLength(3);
    expect(
      (screen.getByLabelText("Buscar no extrato") as HTMLInputElement).value,
    ).toBe("");
  });

  it("abre o comprovante do Pix enviado e preserva os filtros ao voltar", async () => {
    await setup();
    await searchFor("tomas");
    fireEvent.click(
      screen.getByRole("button", { name: /Abrir comprovante: Pix enviado/ }),
    );
    expect(screen.getByRole("heading", { name: "Comprovante" })).toBeTruthy();
    expect(screen.getByText("Tomás Cúmulo")).toBeTruthy();
    expect(screen.getByText("tomas@nimbo.test")).toBeTruthy();
    expect(screen.getByText("Almoço de sexta")).toBeTruthy();
    expect(screen.getByText("b")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Voltar" }));
    expect(
      (screen.getByLabelText("Buscar no extrato") as HTMLInputElement).value,
    ).toBe("tomas");
    expect(rows()).toHaveLength(1);
  });

  it("abre Pix recebido mostrando quem enviou", async () => {
    await setup();
    fireEvent.click(
      screen.getByRole("button", { name: /Abrir comprovante: Pix recebido/ }),
    );
    expect(screen.getByText("De")).toBeTruthy();
    expect(screen.getByText("Íris Garoa")).toBeTruthy();
    expect(
      screen.getByRole("button", { name: "Copiar comprovante" }),
    ).toBeTruthy();
  });

  it("carrega somente 50 lançamentos e usa o cursor para buscar os anteriores", async () => {
    const entries = Array.from({ length: 120 }, (_, i) =>
      tx("page-" + i, daysAgo(119 - i)),
    );
    await setup({ ...statement, transactions: entries });
    expect(rows()).toHaveLength(50);
    expect(vi.mocked(getStatementPage).mock.lastCall?.[1]).toMatchObject({
      limit: 50,
    });
    fireEvent.click(screen.getByRole("button", { name: "Carregar mais" }));
    await waitFor(() => expect(rows()).toHaveLength(100));
    expect(vi.mocked(getStatementPage).mock.lastCall?.[1]).toMatchObject({
      before: "page-70",
    });
    fireEvent.click(screen.getByRole("button", { name: "Carregar mais" }));
    await waitFor(() => expect(rows()).toHaveLength(120));
    expect(screen.queryByRole("button", { name: "Carregar mais" })).toBeNull();
  });

  it("extrato vazio não mostra filtros", async () => {
    await setup({ ...statement, transactions: [] });
    expect(screen.getByText(/Seu extrato está vazio/)).toBeTruthy();
    expect(screen.queryByLabelText("Buscar no extrato")).toBeNull();
  });
});
