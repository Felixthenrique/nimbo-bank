// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Deposit } from './Deposit';
import { withCsrf } from '../testing/csrf';

const ME = '11111111-1111-4111-8111-111111111111';

let fetchMock: ReturnType<typeof vi.fn>;

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

function credit(amountCents: number, balanceAfterCents: number) {
  return {
    transactionId: '33333333-3333-4333-8333-333333333333',
    type: 'DEPOSIT',
    amountCents,
    balanceAfterCents,
    counterpartyAccountId: null,
    timestamp: '2026-12-22T15:00:00Z',
  };
}

function setup(balanceCents = 5000) {
  const onSettled = vi.fn();
  render(<Deposit accountId={ME} balanceCents={balanceCents} onSettled={onSettled} onExit={vi.fn()} />);
  return { onSettled };
}

const fill = (amount: string) => fireEvent.change(screen.getByPlaceholderText('0,00'), { target: { value: amount } });
const next = () => fireEvent.click(screen.getByRole('button', { name: 'Continuar' }));
const posts = () => fetchMock.mock.calls.filter(([, init]) => init?.method === 'POST');

beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal('fetch', withCsrf(fetchMock));
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe('Crédito de teste', () => {
  it('deixa claro que o crédito é fictício', () => {
    setup();
    expect(screen.getByText(/Crédito fictício para testar o simulador/)).toBeTruthy();
  });

  it('revisa, envia uma única vez e mostra o resultado da API', async () => {
    let finish!: (r: Response) => void;
    fetchMock.mockReturnValue(new Promise<Response>((resolve) => (finish = resolve)));
    const { onSettled } = setup();

    fill('10,5');
    next();
    expect(screen.getByText('Revise antes de confirmar')).toBeTruthy();
    // A Testing Library normaliza o espaço não separável de formatBRL para espaço comum.
    expect(screen.getByText('R$ 10,50')).toBeTruthy();
    expect(screen.getByText('R$ 60,50')).toBeTruthy(); // saldo estimado

    const confirm = screen.getByRole('button', { name: 'Confirmar crédito de teste' });
    fireEvent.click(confirm);
    fireEvent.click(confirm);
    fireEvent.click(confirm);

    // O envio espera o token CSRF (GET /auth/csrf) antes do POST; os cliques extras não geram outro.
    await waitFor(() => expect(posts()).toHaveLength(1));
    expect(posts()).toHaveLength(1);
    expect(posts()[0][0]).toBe(`/api/accounts/${ME}/deposits`);
    expect(posts()[0][1].body).toBe('{"amountCents":1050}');
    expect(screen.getByText('Revise antes de confirmar')).toBeTruthy();
    expect((screen.getByRole('button', { name: 'Enviando…' }) as HTMLButtonElement).disabled).toBe(true);
    expect(document.querySelector('.processing-screen')).toBeNull();
    expect(screen.queryByText('Crédito de teste concluído')).toBeNull();

    // A resposta da API basta; não precisamos avançar nenhum timer.
    await act(async () => finish(json(200, credit(1050, 6050))));
    expect(screen.getByText('Crédito de teste concluído')).toBeTruthy();
    expect(screen.getByText('R$ 60,50')).toBeTruthy(); // novo saldo vindo da resposta
    expect(onSettled).toHaveBeenCalledOnce();
    expect(posts()).toHaveLength(1);
  });

  it('recusa valor inválido', () => {
    setup();
    fill('10,999');
    next();
    expect(screen.getByText(/Digite um valor válido/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('não envia crédito que passaria do saldo máximo', () => {
    setup(2_147_483_647 - 100);
    fill('1,01');
    next();
    expect(screen.getByText(/passaria do saldo máximo/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('mostra a recusa da API e permite revisar sem reenviar sozinho', async () => {
    fetchMock.mockResolvedValue(json(422, { status: 422, code: 'BALANCE_LIMIT_EXCEEDED', detail: '' }));
    setup();
    fill('20');
    next();
    fireEvent.click(screen.getByRole('button', { name: 'Confirmar crédito de teste' }));

    expect(await screen.findByText('Operação não concluída')).toBeTruthy();
    expect(screen.getByText(/saldo máximo permitido/)).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Revisar e tentar de novo' }));
    expect((screen.getByPlaceholderText('0,00') as HTMLInputElement).value).toBe('20,00');
    expect(posts()).toHaveLength(1);
  });

  it('após falha de rede, pede para conferir o extrato em vez de tentar de novo', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
    setup();
    fill('5');
    next();
    fireEvent.click(screen.getByRole('button', { name: 'Confirmar crédito de teste' }));

    expect(await screen.findByText('Não sabemos se a operação foi concluída')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Conferir extrato' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Revisar e tentar de novo' })).toBeNull();
  });
});
