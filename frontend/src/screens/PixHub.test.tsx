// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { PixHub } from './PixHub';
import { PixPaste } from './PixPaste';
import { withCsrf } from '../testing/csrf';

const KEY_ID = '44444444-4444-4444-8444-444444444444';
const ME = '11111111-1111-4111-8111-111111111111';
const fetchMock = vi.fn();

beforeEach(() => {
  localStorage.clear();
  vi.stubGlobal('fetch', withCsrf(fetchMock));
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  fetchMock.mockReset();
});

function setupHub() {
  const props = { accountId: ME, onBack: vi.fn(), onOpen: vi.fn(), onPickContact: vi.fn(), onNewTransfer: vi.fn() };
  render(<PixHub {...props} />);
  return props;
}

describe('Área Pix', () => {
  it('mostra os quatro atalhos na ordem e abre cada um', () => {
    const { onOpen } = setupHub();
    const nav = screen.getByRole('navigation', { name: 'Atalhos Pix' });
    const labels = within(nav)
      .getAllByRole('button')
      .map((b) => b.textContent);
    expect(labels).toEqual(['Ler QR Code', 'Pix Copia e Cola', 'Minhas chaves', 'Gerar QR Code']);
    // Quebra de linha intencional, sem mudar o nome lido pelo leitor de tela.
    const lines = within(nav)
      .getAllByRole('button')
      .map((b) => [...b.querySelectorAll('.action__line')].map((l) => l.textContent));
    expect(lines).toEqual([
      ['Ler', 'QR Code'],
      ['Pix', 'Copia e Cola'],
      ['Minhas', 'chaves'],
      ['Gerar', 'QR Code'],
    ]);
    for (const label of labels) fireEvent.click(within(nav).getByRole('button', { name: label! }));
    expect(onOpen.mock.calls.map(([t]) => t)).toEqual(['scan', 'paste', 'keys', 'receive']);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('sugere os destinatários de exemplo já criados, do mais recente ao mais antigo', () => {
    const contacts = ['Ana Cirro', 'Bia Garoa', 'Caio Brisa', 'Davi Nimbo', 'Íris Orvalho'].map((name, i) => ({
      name,
      keyType: 'EMAIL',
      key: `p${i}@nimbo.test`,
    }));
    localStorage.setItem(`nimbo.pixContacts.${ME}`, JSON.stringify(contacts));
    // Contatos de outra conta neste navegador não aparecem.
    localStorage.setItem('nimbo.pixContacts.22222222-2222-4222-8222-222222222222', JSON.stringify([{ name: 'Outra Pessoa', keyType: 'EMAIL', key: 'x@nimbo.test' }]));
    const { onPickContact } = setupHub();

    const list = screen.getByRole('list');
    const names = within(list)
      .getAllByRole('button')
      .map((b) => b.querySelector('.recipient__main > span')?.textContent);
    expect(names).toEqual(['Íris Orvalho', 'Davi Nimbo', 'Caio Brisa', 'Bia Garoa']);
    expect(screen.queryByText('Outra Pessoa')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: /Davi Nimbo/ }));
    expect(onPickContact).toHaveBeenCalledWith(contacts[3]);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('mostra o saldo respeitando a preferência de ocultar', () => {
    render(<PixHub accountId={ME} balanceCents={5000} onBack={vi.fn()} onOpen={vi.fn()} onPickContact={vi.fn()} onNewTransfer={vi.fn()} />);
    expect(screen.getByText('R$ 50,00')).toBeTruthy();
    cleanup();
    localStorage.setItem('nimbo.hideBalance', '1');
    render(<PixHub accountId={ME} balanceCents={5000} onBack={vi.fn()} onOpen={vi.fn()} onPickContact={vi.fn()} onNewTransfer={vi.fn()} />);
    expect(screen.queryByText('R$ 50,00')).toBeNull();
    expect(screen.getByLabelText('Saldo oculto')).toBeTruthy();
  });

  it('recupera o Pix pendente registrado neste navegador sem enviar outro Pix', async () => {
    const id = '33333333-3333-4333-8333-333333333333';
    const fingerprintKey = 'nimbo.pendingMovement.' + 'a'.repeat(64);
    localStorage.setItem(fingerprintKey, id);
    localStorage.setItem(`nimbo.pendingPix.${ME}.${id}`, JSON.stringify({
      id, fingerprintKey, createdAt: '2026-12-28T00:00:00Z',
    }));
    localStorage.setItem(`nimbo.pendingPix.22222222-2222-4222-8222-222222222222.${id}`,
      JSON.stringify({ id, fingerprintKey, createdAt: '2026-12-28T00:00:00Z' }));
    fetchMock
      .mockResolvedValueOnce(new Response(JSON.stringify({ status: 'UNCONFIRMED', receipt: null })))
      .mockResolvedValueOnce(new Response(JSON.stringify({ status: 'COMPLETED', receipt: {
        transactionId: '44444444-4444-4444-8444-444444444444', type: 'TRANSFER_OUT',
        amountCents: 100, balanceAfterCents: 900, counterpartyAccountId: null,
        counterpartyName: 'Lia Cirro', pixKey: 'lia@nimbo.test', pixKeyType: 'EMAIL',
        timestamp: '2026-12-28T00:00:00Z',
      } })));
    setupHub();
    expect(screen.getAllByRole('button', { name: 'Consultar situação' })).toHaveLength(1);
    fireEvent.click(screen.getByRole('button', { name: 'Consultar situação' }));
    expect(await screen.findByText(/servidor ainda não confirmou/)).toBeTruthy();
    expect(localStorage.getItem(fingerprintKey)).toBe(id);
    fireEvent.click(screen.getByRole('button', { name: 'Consultar situação' }));
    expect(await screen.findByRole('heading', { name: 'Comprovante' })).toBeTruthy();
    expect(screen.getByText('Lia Cirro')).toBeTruthy();
    expect(fetchMock.mock.calls.every(([url, init]) =>
      url === `/api/accounts/${ME}/movements/${id}` && (!init?.method || init.method === 'GET'))).toBe(true);
    expect(localStorage.getItem(fingerprintKey)).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Voltar' }));
    expect(screen.queryByText('Pix pendentes de confirmação')).toBeNull();
  });

  it('sem sugestões, explica como criar um destinatário; Nova transferência fica na base', () => {
    const { onNewTransfer, onBack } = setupHub();
    expect(screen.getByText(/Ainda não há destinatários de exemplo/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Nova transferência' }));
    expect(onNewTransfer).toHaveBeenCalledOnce();
    fireEvent.click(screen.getByRole('button', { name: 'Voltar' }));
    expect(onBack).toHaveBeenCalledOnce();
  });
});

describe('Pix Copia e Cola', () => {
  function setupPaste() {
    const onCode = vi.fn();
    render(<PixPaste onBack={vi.fn()} onCode={onCode} />);
    const field = screen.getByLabelText('Código Pix');
    const submit = (text: string) => {
      fireEvent.change(field, { target: { value: text } });
      fireEvent.click(screen.getByRole('button', { name: 'Continuar' }));
    };
    return { onCode, submit, field };
  }

  it('campo simples, sem espaço de erro vazio, e botão compacto de colar', async () => {
    const readText = vi.fn().mockResolvedValue(`NIMBO-PIX|1|CPF|12345678909|${KEY_ID}|`);
    Object.defineProperty(navigator, 'clipboard', { value: { readText }, configurable: true });
    const { field, onCode } = setupPaste();
    expect(field.getAttribute('placeholder')).toBe('Cole o código aqui');
    expect(screen.queryByRole('alert')).toBeNull();
    expect(document.querySelector('.field__error')).toBeNull();

    await act(async () => {
      fireEvent.click(screen.getByRole('button', { name: 'Colar' }));
    });
    expect((field as HTMLTextAreaElement).value).toBe(`NIMBO-PIX|1|CPF|12345678909|${KEY_ID}|`);
    // Colar não avança sozinho: é preciso tocar em Continuar.
    expect(onCode).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Continuar' }));
    expect(onCode).toHaveBeenCalledOnce();
  });

  it('aceita o mesmo texto do QR Code', () => {
    const { onCode, submit } = setupPaste();
    submit(` NIMBO-PIX|1|CPF|12345678909|${KEY_ID}|500\n`);
    expect(onCode).toHaveBeenCalledWith({ keyType: 'CPF', key: '12345678909', keyId: KEY_ID, amountCents: 500 });
  });

  it.each([
    ['', /Cole ou leia/],
    ['00020126360014br.gov.bcb.pix0114+55119000000015204000053039865802BR6304ABCD', /banco real/],
    ['https://nimbo.example/pix', /não abre links/],
    ['qualquer texto', /não é um código Pix do Nimbo/],
    [`NIMBO-PIX|1|EMAIL|lia@nimbo.test|${KEY_ID}|12.50`, /inválido ou incompleto/],
    [`NIMBO-PIX|9|EMAIL|lia@nimbo.test|${KEY_ID}|`, /outra versão/],
  ])('recusa %j', (text, message) => {
    const { onCode, submit } = setupPaste();
    submit(text);
    expect(screen.getByRole('alert').textContent).toMatch(message);
    expect(onCode).not.toHaveBeenCalled();
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
