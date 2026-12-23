// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Welcome } from './Welcome';

const OLD = '11111111-1111-4111-8111-111111111111';
const NEW = '22222222-2222-4222-8222-222222222222';

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

let fetchMock: ReturnType<typeof vi.fn>;

beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal('fetch', fetchMock);
  localStorage.clear();
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const useTest = () => fireEvent.click(screen.getByRole('button', { name: 'Usar conta de teste' }));

describe('Welcome', () => {
  it('sem conta salva, abre uma nova na API', async () => {
    fetchMock.mockResolvedValue(json(200, NEW));
    const onEnter = vi.fn();
    render(<Welcome notice={null} onEnter={onEnter} />);

    useTest();
    await waitFor(() => expect(onEnter).toHaveBeenCalledWith(NEW));
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('reaproveita a conta salva quando ela existe', async () => {
    localStorage.setItem('nimbo.account', OLD);
    fetchMock.mockResolvedValue(json(200, { accountId: OLD, balanceCents: 0, transactions: [] }));
    const onEnter = vi.fn();
    render(<Welcome notice={null} onEnter={onEnter} />);

    useTest();
    await waitFor(() => expect(onEnter).toHaveBeenCalledWith(OLD));
  });

  it('se o servidor perdeu a conta salva, abre outra e explica', async () => {
    localStorage.setItem('nimbo.account', OLD);
    fetchMock.mockImplementation(async (url: string) =>
      url === '/api/accounts' ? json(200, NEW) : json(404, { status: 404, code: 'ACCOUNT_NOT_FOUND' }),
    );
    const onEnter = vi.fn();
    render(<Welcome notice={null} onEnter={onEnter} />);

    useTest();
    await waitFor(() => expect(onEnter).toHaveBeenCalledWith(NEW, expect.stringMatching(/não existe mais/)));
  });

  it('com a API fora do ar, mostra o erro e libera o botão', async () => {
    fetchMock.mockResolvedValue(new Response('', { status: 502 }));
    const onEnter = vi.fn();
    render(<Welcome notice={null} onEnter={onEnter} />);

    useTest();
    expect(await screen.findByRole('alert')).toHaveProperty('textContent', expect.stringMatching(/API está rodando/));
    expect(screen.getByRole('button', { name: 'Usar conta de teste' })).toHaveProperty('disabled', false);
    expect(onEnter).not.toHaveBeenCalled();
  });

  it('restaura pelo ID e recusa formato inválido', async () => {
    fetchMock.mockResolvedValue(json(200, { accountId: OLD, balanceCents: 0, transactions: [] }));
    const onEnter = vi.fn();
    render(<Welcome notice={null} onEnter={onEnter} />);

    fireEvent.click(screen.getByRole('button', { name: 'Restaurar pelo ID' }));
    const input = screen.getByLabelText('ID da conta');
    fireEvent.change(input, { target: { value: 'não é um id' } });
    fireEvent.click(screen.getByRole('button', { name: 'Restaurar conta' }));
    expect(screen.getByRole('alert').textContent).toMatch(/formato UUID/);
    expect(fetchMock).not.toHaveBeenCalled();

    fireEvent.change(input, { target: { value: ` ${OLD.toUpperCase()} ` } });
    fireEvent.click(screen.getByRole('button', { name: 'Restaurar conta' }));
    await waitFor(() => expect(onEnter).toHaveBeenCalledWith(OLD));
  });
});
