import type { Transaction } from "./api";
import { transactionLabel, typeLabel } from "./format";
import { formatPixKey } from "./pix";

// Filtros do extrato. As datas são do fuso local do navegador e vêm como "AAAA-MM-DD",
// o mesmo formato dos campos <input type="date">.

export type Preset = "all" | "today" | "7d" | "30d" | "month" | "custom";

export const presetLabel: Record<Preset, string> = {
  all: "Tudo",
  today: "Hoje",
  "7d": "7 dias",
  "30d": "30 dias",
  month: "Este mês",
  custom: "Período",
};

export interface Filters {
  start: string;
  end: string;
  query: string;
}

export function toDateInput(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

/** Meia-noite local do dia informado, ou null se a data for inválida. */
export function startOfLocalDay(value: string, plusDays = 0): Date | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  if (!match) return null;
  const [year, month, day] = [
    Number(match[1]),
    Number(match[2]) - 1,
    Number(match[3]),
  ];
  const date = new Date(year, month, day);
  // Recusa datas como 2026-02-31, que o Date ajustaria sozinho para março.
  if (
    date.getFullYear() !== year ||
    date.getMonth() !== month ||
    date.getDate() !== day
  )
    return null;
  return new Date(year, month, day + plusDays);
}

/** Início e fim (inclusive) de cada atalho, relativos ao dia de hoje. */
export function presetRange(
  preset: Preset,
  now = new Date(),
): { start: string; end: string } {
  const today = toDateInput(now);
  const daysAgo = (n: number) =>
    toDateInput(new Date(now.getFullYear(), now.getMonth(), now.getDate() - n));
  switch (preset) {
    case "today":
      return { start: today, end: today };
    case "7d":
      return { start: daysAgo(6), end: today };
    case "30d":
      return { start: daysAgo(29), end: today };
    case "month":
      return {
        start: toDateInput(new Date(now.getFullYear(), now.getMonth(), 1)),
        end: today,
      };
    default:
      return { start: "", end: "" };
  }
}

/** Mensagem de erro do período, ou null se estiver válido (campos vazios significam sem limite). */
export function periodError({
  start,
  end,
}: Pick<Filters, "start" | "end">): string | null {
  const from = start ? startOfLocalDay(start) : null;
  const to = end ? startOfLocalDay(end) : null;
  if ((start && !from) || (end && !to)) return "Data inválida.";
  if (from && to && from > to)
    return "A data inicial precisa ser anterior ou igual à final.";
  return null;
}

/** Remove acentos e diferenças de maiúsculas: "Cúmulo" e "cumulo" ficam iguais. */
export function normalizeText(text: string): string {
  return text.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
}

function searchableText(t: Transaction): string {
  const parts = [
    transactionLabel(t),
    typeLabel[t.type],
    t.counterpartyName,
    t.description,
  ];
  if (t.pixKey && t.pixKeyType)
    parts.push(t.pixKey, formatPixKey(t.pixKeyType, t.pixKey));
  return normalizeText(parts.filter(Boolean).join(" "));
}

/**
 * Aplica período e busca. Cada palavra da busca precisa aparecer no nome, descrição, chave ou
 * tipo do lançamento. O dia final é inclusivo: vai até a meia-noite do dia seguinte, exclusiva.
 */
export function filterTransactions(
  items: Transaction[],
  filters: Filters,
): Transaction[] {
  if (periodError(filters)) return [];
  const from = filters.start
    ? startOfLocalDay(filters.start)!.getTime()
    : -Infinity;
  const to = filters.end
    ? startOfLocalDay(filters.end, 1)!.getTime()
    : Infinity;
  const words = normalizeText(filters.query).split(/\s+/).filter(Boolean);

  return items.filter((t) => {
    const time = new Date(t.timestamp).getTime();
    if (time < from || time >= to) return false;
    if (words.length === 0) return true;
    const text = searchableText(t);
    return words.every((word) => text.includes(word));
  });
}
