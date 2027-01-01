import { describe, expect, it } from "vitest";
import type { Transaction } from "./api";
import {
  filterTransactions,
  normalizeText,
  periodError,
  presetRange,
  startOfLocalDay,
  toDateInput,
} from "./history";

// Horários montados no fuso local, como o usuário vê no extrato.
const at = (y: number, m: number, d: number, h = 12, min = 0, s = 0, ms = 0) =>
  new Date(y, m - 1, d, h, min, s, ms).toISOString();

let seq = 0;
function tx(timestamp: string, extra: Partial<Transaction> = {}): Transaction {
  seq += 1;
  return {
    transactionId: `t${seq}`,
    type: "DEPOSIT",
    amountCents: 100,
    balanceAfterCents: 100,
    counterpartyAccountId: null,
    timestamp,
    ...extra,
  };
}

const none = { start: "", end: "", query: "" };

describe("período", () => {
  const items = [
    tx(at(2026, 12, 20, 23, 59, 59, 999)), // último instante antes do início
    tx(at(2026, 12, 21, 0, 0, 0, 0)), // início exato
    tx(at(2026, 12, 22, 23, 59, 59, 999)), // último instante do dia final
    tx(at(2026, 12, 23, 0, 0, 0, 0)), // meia-noite seguinte: fora
  ];

  it("inclui o dia inicial e o final inteiros, no horário local", () => {
    const result = filterTransactions(items, {
      ...none,
      start: "2026-12-21",
      end: "2026-12-22",
    });
    expect(result).toEqual([items[1], items[2]]);
  });

  it("um único dia", () => {
    expect(
      filterTransactions(items, {
        ...none,
        start: "2026-12-22",
        end: "2026-12-22",
      }),
    ).toEqual([items[2]]);
  });

  it("só início ou só fim", () => {
    expect(filterTransactions(items, { ...none, start: "2026-12-22" })).toEqual(
      [items[2], items[3]],
    );
    expect(filterTransactions(items, { ...none, end: "2026-12-20" })).toEqual([
      items[0],
    ]);
  });

  it("período invertido ou data inexistente não mostra resultados", () => {
    expect(periodError({ start: "2026-12-22", end: "2026-12-21" })).toMatch(
      /anterior ou igual/,
    );
    expect(
      filterTransactions(items, {
        ...none,
        start: "2026-12-22",
        end: "2026-12-21",
      }),
    ).toEqual([]);
    expect(periodError({ start: "2026-02-31", end: "" })).toBe(
      "Data inválida.",
    );
    expect(periodError({ start: "", end: "" })).toBeNull();
  });

  it("atalhos relativos a hoje", () => {
    const now = new Date(2026, 11, 22, 9, 30);
    expect(presetRange("today", now)).toEqual({
      start: "2026-12-22",
      end: "2026-12-22",
    });
    expect(presetRange("7d", now)).toEqual({
      start: "2026-12-16",
      end: "2026-12-22",
    });
    expect(presetRange("30d", now)).toEqual({
      start: "2026-11-23",
      end: "2026-12-22",
    });
    expect(presetRange("month", now)).toEqual({
      start: "2026-12-01",
      end: "2026-12-22",
    });
    expect(presetRange("all", now)).toEqual({ start: "", end: "" });
    // Virada de ano.
    expect(presetRange("7d", new Date(2027, 0, 3))).toEqual({
      start: "2026-12-28",
      end: "2027-01-03",
    });
  });

  it("converte datas no fuso local", () => {
    expect(toDateInput(new Date(2026, 0, 5, 23, 59))).toBe("2026-01-05");
    expect(startOfLocalDay("2026-12-31", 1)).toEqual(new Date(2027, 0, 1));
  });
});

describe("busca", () => {
  const lunch = tx(at(2026, 12, 21), {
    type: "TRANSFER_OUT",
    counterpartyName: "Tomás Cúmulo",
    pixKeyType: "EMAIL",
    pixKey: "tomas.4821@nimbo.test",
    description: "Almoço de sexta",
  });
  const received = tx(at(2026, 12, 22), {
    type: "TRANSFER_IN",
    counterpartyName: "Íris Garoa",
    pixKeyType: "CPF",
    pixKey: "12345678909",
    description: null,
  });
  const credit = tx(at(2026, 12, 20));
  const items = [credit, lunch, received];
  const search = (query: string) =>
    filterTransactions(items, { ...none, query });

  it("ignora acentos e maiúsculas no nome e na descrição", () => {
    expect(search("tomas cumulo")).toEqual([lunch]);
    expect(search("ALMOCO")).toEqual([lunch]);
    expect(search("íris")).toEqual([received]);
    expect(search("iris garoa")).toEqual([received]);
  });

  it("busca pelo tipo do lançamento e pela chave", () => {
    expect(search("pix")).toEqual([lunch, received]);
    expect(search("pix recebido")).toEqual([received]);
    expect(search("crédito de teste")).toEqual([credit]);
    expect(search("123.456.789-09")).toEqual([received]);
    expect(search("nimbo.test")).toEqual([lunch]);
  });

  it("todas as palavras precisam aparecer", () => {
    expect(search("almoço garoa")).toEqual([]);
    expect(search("   ")).toEqual(items);
  });

  it("combina busca e período", () => {
    expect(
      filterTransactions(items, {
        start: "2026-12-22",
        end: "2026-12-22",
        query: "pix",
      }),
    ).toEqual([received]);
    expect(
      filterTransactions(items, {
        start: "2026-12-22",
        end: "2026-12-22",
        query: "almoço",
      }),
    ).toEqual([]);
  });

  it("normaliza texto", () => {
    expect(normalizeText("Cúmulo ÍRIS ção")).toBe("cumulo iris cao");
  });
});
