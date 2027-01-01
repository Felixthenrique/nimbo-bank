import type { Transaction } from "./api";

/** "3f2a9c1d…7b4e": suficiente para reconhecer a conta sem ocupar a tela. */
export function shortId(id: string): string {
  return `${id.slice(0, 8)}…${id.slice(-4)}`;
}

// O depósito é um crédito fictício: não há integração com bancos nem dinheiro real.
export const typeLabel: Record<Transaction["type"], string> = {
  INITIAL_BALANCE: "Saldo inicial",
  DEPOSIT: "Crédito de teste",
  WITHDRAWAL: "Saque",
  TRANSFER_OUT: "Transferência enviada",
  TRANSFER_IN: "Transferência recebida",
  LOAN_DISBURSEMENT: "Empréstimo contratado",
  LOAN_REPAYMENT: "Parcela de empréstimo",
  CARD_PAYMENT: "Pagamento de fatura",
  CARD_ANTICIPATION: "Antecipação de parcelas",
  RESERVE_SAVE: "Guardado no Nimbo Reserva",
  RESERVE_REDEEM: "Resgate do Nimbo Reserva",
};

/** Título do lançamento; transferências feitas por chave aparecem como Pix. */
export function transactionLabel(t: Transaction): string {
  if (t.pixKey)
    return t.type === "TRANSFER_OUT" ? "Pix enviado" : "Pix recebido";
  return typeLabel[t.type];
}

export function isCredit(t: Transaction): boolean {
  return (
    t.type === "INITIAL_BALANCE" ||
    t.type === "DEPOSIT" ||
    t.type === "TRANSFER_IN" ||
    t.type === "LOAN_DISBURSEMENT" ||
    t.type === "RESERVE_REDEEM"
  );
}

const time = new Intl.DateTimeFormat("pt-BR", {
  hour: "2-digit",
  minute: "2-digit",
});
const day = new Intl.DateTimeFormat("pt-BR", {
  day: "numeric",
  month: "long",
  year: "numeric",
});
const full = new Intl.DateTimeFormat("pt-BR", {
  dateStyle: "short",
  timeStyle: "medium",
});

export const formatTime = (iso: string) => time.format(new Date(iso));
export const formatDay = (iso: string) => day.format(new Date(iso));
export const formatDateTime = (iso: string) => full.format(new Date(iso));
