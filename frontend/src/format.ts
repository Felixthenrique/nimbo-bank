import type { Transaction } from './api';

/** "3f2a9c1d…7b4e": suficiente para reconhecer a conta sem ocupar a tela. */
export function shortId(id: string): string {
  return `${id.slice(0, 8)}…${id.slice(-4)}`;
}

export const typeLabel: Record<Transaction['type'], string> = {
  DEPOSIT: 'Depósito',
  WITHDRAWAL: 'Saque',
  TRANSFER_OUT: 'Transferência enviada',
  TRANSFER_IN: 'Transferência recebida',
};

export function isCredit(t: Transaction): boolean {
  return t.type === 'DEPOSIT' || t.type === 'TRANSFER_IN';
}

const time = new Intl.DateTimeFormat('pt-BR', { hour: '2-digit', minute: '2-digit' });
const day = new Intl.DateTimeFormat('pt-BR', { day: 'numeric', month: 'long', year: 'numeric' });
const full = new Intl.DateTimeFormat('pt-BR', { dateStyle: 'short', timeStyle: 'medium' });

export const formatTime = (iso: string) => time.format(new Date(iso));
export const formatDay = (iso: string) => day.format(new Date(iso));
export const formatDateTime = (iso: string) => full.format(new Date(iso));
