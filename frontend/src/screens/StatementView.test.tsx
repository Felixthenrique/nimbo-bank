// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Statement, Transaction } from '../api';
import { toDateInput } from '../history';
import { StatementView } from './StatementView';

beforeEach(() => localStorage.clear());
afterEach(cleanup);

const now = new Date();
const daysAgo = (n: number, hour = 12) =>
  new Date(now.getFullYear(), now.getMonth(), now.getDate() - n, hour).toISOString();

function tx(id: string, timestamp: string, extra: Partial<Transaction> = {}): Transaction {
  return {
    transactionId: id,
    type: 'DEPOSIT',
    amountCents: 1000,
    balanceAfterCents: 1000,
    counterpartyAccountId: null,
    timestamp,
    ...extra,
  };
}

const statement: Statement = {
  accountId: '11111111-1111-4111-8111-111111111111',
  holderName: 'Lia Cirro',
  balanceCents: 3000,
  transactions: [
    tx('a', daysAgo(40)),
    tx('b', daysAgo(3), {
      type: 'TRANSFER_OUT',
      counterpartyName: 'Tomás Cúmulo',
      pixKeyType: 'EMAIL',
      pixKey: 'tomas@nimbo.test',
      description: 'Almoço de sexta',
    }),
    tx('c', daysAgo(0), {
      type: 'TRANSFER_IN',
      counterpartyName: 'Íris Garoa',
      pixKeyType: 'CPF',
      pixKey: '12345678909',
    }),
  ],
};

function setup(s: Statement = statement) {
  render(<StatementView statement={s} error={null} loading={false} onRefresh={vi.fn()} onBack={vi.fn()} />);
}

const searchFor = (q: string) => fireEvent.change(screen.getByLabelText('Buscar no extrato'), { target: { value: q } });
const preset = (name: string) => fireEvent.click(screen.getByRole('button', { name }));
const rows = () => screen.queryAllByRole('listitem');

describe('Extrato com filtros', () => {
  it('oculta o saldo atual sem ocultar os valores de cada lançamento', () => {
    localStorage.setItem('nimbo.hideBalance', '1');
    setup();
    expect(screen.queryByText('R$ 30,00')).toBeNull();
    expect(screen.getAllByRole('button', { name: /R\$\s10,00/ })).toHaveLength(3);
    fireEvent.click(screen.getByRole('button', { name: 'Mostrar saldo' }));
    expect(screen.getByText('R$ 30,00')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Ocultar saldo' }));
    cleanup();
    setup();
    expect(screen.getByLabelText('Saldo oculto')).toBeTruthy();
    expect(screen.getAllByRole('button', { name: /R\$\s10,00/ })).toHaveLength(3);
  });

  it('mostra nomes e descrições vindos da API', () => {
    setup();
    expect(rows()).toHaveLength(3);
    expect(screen.getByText(/para Tomás Cúmulo/)).toBeTruthy();
    expect(screen.getByText(/de Íris Garoa/)).toBeTruthy();
    expect(screen.getByText('Almoço de sexta')).toBeTruthy();
    expect(screen.getByText('Pix enviado')).toBeTruthy();
    expect(screen.getByText('Crédito de teste')).toBeTruthy();
  });

  it('busca sem diferenciar acentos e maiúsculas', () => {
    setup();
    searchFor('IRIS');
    expect(rows()).toHaveLength(1);
    expect(screen.getByText(/de Íris Garoa/)).toBeTruthy();
    searchFor('almoco');
    expect(rows()).toHaveLength(1);
    expect(screen.getByText('1 de 3 lançamentos')).toBeTruthy();
  });

  it('filtra por atalho de período e combina com a busca', () => {
    setup();
    preset('Hoje');
    expect(rows()).toHaveLength(1);
    preset('7 dias');
    expect(rows()).toHaveLength(2);
    searchFor('tomas');
    expect(rows()).toHaveLength(1);
    preset('Tudo');
    searchFor('');
    expect(rows()).toHaveLength(3);
  });

  it('período personalizado com datas locais e validação', () => {
    setup();
    preset('Período');
    const from = screen.getByLabelText('De');
    const to = screen.getByLabelText('Até');
    fireEvent.change(from, { target: { value: toDateInput(new Date(daysAgo(3))) } });
    fireEvent.change(to, { target: { value: toDateInput(new Date(daysAgo(3))) } });
    expect(rows()).toHaveLength(1);

    fireEvent.change(from, { target: { value: toDateInput(new Date(daysAgo(0))) } });
    expect(screen.getByRole('alert').textContent).toMatch(/anterior ou igual/);
    expect(rows()).toHaveLength(0);
  });

  it('estado sem resultados permite limpar os filtros', () => {
    setup();
    searchFor('nada parecido');
    const empty = screen.getByText('Nenhum lançamento encontrado com esses filtros.').parentElement!;
    fireEvent.click(within(empty).getByRole('button', { name: 'Limpar filtros' }));
    expect(rows()).toHaveLength(3);
    expect((screen.getByLabelText('Buscar no extrato') as HTMLInputElement).value).toBe('');
  });

  it('abre o comprovante do Pix enviado e preserva os filtros ao voltar', () => {
    setup();
    searchFor('tomas');
    fireEvent.click(screen.getByRole('button', { name: /Abrir comprovante: Pix enviado/ }));
    expect(screen.getByRole('heading', { name: 'Comprovante' })).toBeTruthy();
    expect(screen.getByText('Tomás Cúmulo')).toBeTruthy();
    expect(screen.getByText('tomas@nimbo.test')).toBeTruthy();
    expect(screen.getByText('Almoço de sexta')).toBeTruthy();
    expect(screen.getByText('b')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Voltar' }));
    expect((screen.getByLabelText('Buscar no extrato') as HTMLInputElement).value).toBe('tomas');
    expect(rows()).toHaveLength(1);
  });

  it('abre Pix recebido mostrando quem enviou', () => {
    setup();
    fireEvent.click(screen.getByRole('button', { name: /Abrir comprovante: Pix recebido/ }));
    expect(screen.getByText('De')).toBeTruthy();
    expect(screen.getByText('Íris Garoa')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Copiar comprovante' })).toBeTruthy();
  });

  it('extrato vazio não mostra filtros', () => {
    setup({ ...statement, transactions: [] });
    expect(screen.getByText(/Seu extrato está vazio/)).toBeTruthy();
    expect(screen.queryByLabelText('Buscar no extrato')).toBeNull();
  });
});
