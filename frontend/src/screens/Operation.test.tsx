// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Operation, type OpKind } from './Operation';

const ME = '11111111-1111-4111-8111-111111111111';
const FRIEND = '22222222-2222-4222-8222-222222222222';

let fetchMock: ReturnType<typeof vi.fn>;

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

function tx(type: string, amountCents: number, balanceAfterCents: number) {
  return {
    transactionId: '33333333-3333-4333-8333-333333333333',
    type,
    amountCents,
    balanceAfterCents,
    counterpartyAccountId: type === 'TRANSFER_OUT' ? FRIEND : null,
    timestamp: '2026-12-22T15:00:00Z',
  };
}

function setup(kind: OpKind, balanceCents = 5000) {
  const onSettled = vi.fn();
  render(<Operation kind={kind} accountId={ME} balanceCents={balanceCents} onSettled={onSettled} onExit={vi.fn()} />);
  return { onSettled };
}

function fill(amount: string) {
  fireEvent.change(screen.getByPlaceholderText('0,00'), { target: { value: amount } });
}

const next = () => fireEvent.click(screen.getByRole('button', { name: 'Continuar' }));
const posts = () => fetchMock.mock.calls.filter(([, init]) => init?.method === 'POST');

beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal('fetch', fetchMock);
  localStorage.clear();
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe('Operation', () => {
  it('revisa, envia uma única vez e mostra o resultado da API', async () => {
    let finish!: (r: Response) => void;
    fetchMock.mockReturnValue(new Promise<Response>((resolve) => (finish = resolve)));
    const { onSettled } = setup('deposit');

    fill('10,5');
    next();
    expect(screen.getByText('Revise antes de confirmar')).toBeTruthy();
    // A Testing Library normaliza o espaço não separável de formatBRL para espaço comum.
    expect(screen.getByText('R$ 10,50')).toBeTruthy();
    expect(screen.getByText('R$ 60,50')).toBeTruthy(); // saldo estimado

    const confirm = screen.getByRole('button', { name: 'Confirmar depósito' });
    fireEvent.click(confirm);
    fireEvent.click(confirm);
    fireEvent.click(confirm);

    expect(posts()).toHaveLength(1);
    expect(posts()[0][1].body).toBe('{"amountCents":1050}');
    expect(screen.getByRole('button', { name: /Enviando/ })).toHaveProperty('disabled', true);

    finish(json(200, tx('DEPOSIT', 1050, 6050)));
    expect(await screen.findByText('Depósito concluído')).toBeTruthy();
    expect(screen.getByText('R$ 60,50')).toBeTruthy(); // novo saldo vindo da resposta
    expect(onSettled).toHaveBeenCalledOnce();
    expect(posts()).toHaveLength(1);
  });

  it('não envia saque acima do saldo conhecido', () => {
    setup('withdraw', 5000);
    fill('50,01');
    next();
    expect(screen.getByText(/Saldo insuficiente\. Disponível: R\$ 50,00/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('recusa valor inválido', () => {
    setup('deposit');
    fill('10,999');
    next();
    expect(screen.getByText(/Digite um valor válido/)).toBeTruthy();
  });

  it('mostra a recusa da API e permite revisar sem reenviar sozinho', async () => {
    fetchMock.mockResolvedValue(json(422, { status: 422, code: 'INSUFFICIENT_FUNDS', detail: '' }));
    setup('withdraw');
    fill('20');
    next();
    fireEvent.click(screen.getByRole('button', { name: 'Confirmar saque' }));

    expect(await screen.findByText('Operação não concluída')).toBeTruthy();
    expect(screen.getByText('Saldo insuficiente para esta operação.')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Revisar e tentar de novo' }));
    expect((screen.getByPlaceholderText('0,00') as HTMLInputElement).value).toBe('20,00');
    expect(posts()).toHaveLength(1);
  });

  it('após falha de rede, pede para conferir o extrato em vez de tentar de novo', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
    setup('deposit');
    fill('5');
    next();
    fireEvent.click(screen.getByRole('button', { name: 'Confirmar depósito' }));

    expect(await screen.findByText('Não sabemos se a operação foi concluída')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Conferir extrato' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Revisar e tentar de novo' })).toBeNull();
  });

  describe('transferência', () => {
    it('valida o destinatário antes da revisão', () => {
      setup('transfer');
      fill('10');
      next();
      expect(screen.getByText('Informe o ID da conta de destino.')).toBeTruthy();

      const to = screen.getByPlaceholderText('xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx');
      fireEvent.change(to, { target: { value: 'abc' } });
      expect(screen.getByText(/ID inválido/)).toBeTruthy();

      fireEvent.change(to, { target: { value: ME } });
      expect(screen.getByText('Esse é o ID da sua própria conta.')).toBeTruthy();
      expect(fetchMock).not.toHaveBeenCalled();
    });

    it('cria um destinatário de teste na API e transfere para ele', async () => {
      fetchMock.mockImplementation(async (url: string) => {
        if (url === '/api/accounts') return json(200, FRIEND);
        if (url === `/api/accounts/${FRIEND}`) return json(200, 0);
        return json(200, tx('TRANSFER_OUT', 1000, 4000));
      });
      setup('transfer');

      fireEvent.click(screen.getByRole('button', { name: /Criar destinatário de teste/ }));
      await screen.findByText('Destinatário de teste 1');
      expect(JSON.parse(localStorage.getItem('nimbo.recipients')!)).toEqual([FRIEND]);

      fill('10');
      next();
      fireEvent.click(screen.getByRole('button', { name: 'Confirmar transferência' }));
      expect(await screen.findByText('Transferência concluída')).toBeTruthy();

      const sent = fetchMock.mock.calls.find(([url]) => url === '/api/transfers')!;
      expect(JSON.parse(sent[1].body)).toEqual({ fromAccountId: ME, toAccountId: FRIEND, amountCents: 1000 });
    });

    it('explica quando o destinatário não existe', async () => {
      fetchMock.mockResolvedValue(
        json(404, { status: 404, code: 'ACCOUNT_NOT_FOUND', detail: `Account ${FRIEND} was not found.` }),
      );
      setup('transfer');
      fill('10');
      fireEvent.change(screen.getByPlaceholderText('xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx'), {
        target: { value: FRIEND },
      });
      next();
      fireEvent.click(screen.getByRole('button', { name: 'Confirmar transferência' }));
      expect(await screen.findByText(/A conta de destino não existe/)).toBeTruthy();
    });
  });
});
