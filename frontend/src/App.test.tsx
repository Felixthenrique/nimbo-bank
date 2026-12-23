// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';

const ME = '11111111-1111-4111-8111-111111111111';
const KEY_ID = '44444444-4444-4444-8444-444444444444';
const RECIPIENT = { keyId: KEY_ID, holderName: 'Tomás Cúmulo', keyType: 'EMAIL', key: 'tomas.4821@nimbo.test' };

let fetchMock: ReturnType<typeof vi.fn>;
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

const title = () => screen.getByRole('heading', { level: 1 }).textContent;
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const back = () => fireEvent.click(screen.getAllByRole('button', { name: 'Voltar' })[0]);
const mutations = () => fetchMock.mock.calls.filter(([, init]) => init?.method && init.method !== 'GET');

async function enter() {
  render(<App />);
  await act(async () => click('Usar conta de teste'));
  await screen.findByText('R$ 50,00');
}

beforeEach(() => {
  localStorage.clear();
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
  fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/accounts' && init?.method === 'POST') return json(200, ME);
    if (url.endsWith('/statement')) {
      return json(200, { accountId: ME, holderName: 'Lia Cirro', balanceCents: 5000, transactions: [] });
    }
    if (url.endsWith('/pix-keys/random') && init?.method === 'POST') {
      return json(201, { keyId: KEY_ID, type: 'RANDOM', value: '56dbb96e-b8ce-4cf8-a540-88bef44d51de', createdAt: '' });
    }
    if (url.endsWith('/pix-keys')) return json(200, []);
    if (url.includes('/pix/recipient')) return json(200, RECIPIENT);
    return json(500, {});
  });
  vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('navegação', () => {
  it('avatar abre perfil e permite editar apelido sem alterar o nome do titular', async () => {
    await enter();
    click('Abrir perfil');
    expect(title()).toBe('Meu perfil');
    click(/Editar dados/);
    fireEvent.change(screen.getByLabelText('Apelido (opcional)'), { target: { value: 'Lia Horizonte' } });
    click('Salvar dados');
    expect(screen.getByText('Lia Horizonte')).toBeTruthy();
    expect(screen.getByText('Lia Cirro')).toBeTruthy();
    expect((screen.getByRole('button', { name: /Fechar conta/ }) as HTMLButtonElement).disabled).toBe(true);
    back();
    expect(screen.getByRole('heading', { name: 'Olá, Lia' })).toBeTruthy();
    click('Abrir perfil');
    expect(screen.getByText('Lia Horizonte')).toBeTruthy();
    click(/Sair/);
    expect(screen.getByText('Seu banco leve, para testar sem medo.')).toBeTruthy();
    expect(localStorage.getItem('nimbo.account')).toBeNull();
    expect(mutations().map(([url]) => url)).toEqual(['/api/accounts']);
  });

  it('barra inferior navega sem acumular telas e some durante pagamentos', async () => {
    await enter();
    const nav = () => within(screen.getByRole('navigation', { name: 'Navegação principal' }));
    expect(nav().getByRole('button', { name: 'Ir para Início' }).getAttribute('aria-current')).toBe('page');
    fireEvent.click(nav().getByRole('button', { name: 'Ir para Pix' }));
    expect(title()).toBe('Pix');
    expect(nav().getByRole('button', { name: 'Ir para Pix' }).getAttribute('aria-current')).toBe('page');
    fireEvent.click(nav().getByRole('button', { name: 'Ir para Extrato' }));
    expect(title()).toBe('Extrato');
    fireEvent.click(nav().getByRole('button', { name: 'Ir para Menu' }));
    expect(title()).toBe('Menu');
    click(/Minhas chaves/);
    expect(title()).toBe('Minhas chaves Pix');
    expect(screen.queryByRole('navigation', { name: 'Navegação principal' })).toBeNull();
    await act(async () => undefined);
    back();
    expect(title()).toBe('Menu');
    fireEvent.click(nav().getByRole('button', { name: 'Ir para Pix' }));
    click('Nova transferência');
    expect(screen.queryByRole('navigation', { name: 'Navegação principal' })).toBeNull();
    back();
    fireEvent.click(nav().getByRole('button', { name: 'Ir para Início' }));
    expect(title()).toBe('Olá, Lia');
    expect(mutations().map(([url]) => url)).toEqual(['/api/accounts']);
  });

  it('Pix abre a área Pix e cada atalho volta para ela', async () => {
    await enter();
    click('Pix');
    expect(title()).toBe('Pix');
    const shortcuts = () => within(screen.getByRole('navigation', { name: 'Atalhos Pix' }));

    for (const [label, screenTitle] of [
      ['Ler QR Code', 'Ler QR Code'],
      ['Pix Copia e Cola', 'Pix Copia e Cola'],
      ['Minhas chaves', 'Minhas chaves Pix'],
      ['Gerar QR Code', 'Gerar QR Code'],
    ]) {
      fireEvent.click(shortcuts().getByRole('button', { name: label }));
      expect(title()).toBe(screenTitle);
      await act(async () => undefined);
      back();
      expect(title()).toBe('Pix');
    }

    click('Nova transferência');
    expect(screen.getByLabelText('Chave Pix do destinatário')).toBeTruthy();
    back();
    expect(title()).toBe('Pix');
    back();
    expect(screen.getByRole('heading', { name: 'Olá, Lia' })).toBeTruthy();
    expect(mutations().map(([url]) => url)).toEqual(['/api/accounts']);
  });

  it('Gerar QR Code sem chave cria uma aleatória só ao gerar e não movimenta saldo', async () => {
    await enter();
    click('Pix');
    fireEvent.click(within(screen.getByRole('navigation', { name: 'Atalhos Pix' })).getByRole('button', { name: 'Gerar QR Code' }));
    expect(title()).toBe('Gerar QR Code');
    expect(mutations().map(([url]) => url)).toEqual(['/api/accounts']);

    fireEvent.change(screen.getByLabelText('Valor'), { target: { value: '7,50' } });
    await act(async () => click('Gerar QR Code'));
    expect(await screen.findByLabelText('Código Pix Copia e Cola')).toBeTruthy();
    expect(mutations().map(([url]) => url)).toEqual(['/api/accounts', `/api/accounts/${ME}/pix-keys/random`]);
    back();
    expect(title()).toBe('Pix');
  });

  it('Transferir na Home abre a busca por chave e volta para a Home', async () => {
    await enter();
    click('Transferir');
    expect(screen.getByLabelText('Chave Pix do destinatário')).toBeTruthy();
    back();
    expect(screen.getByRole('heading', { name: 'Olá, Lia' })).toBeTruthy();
  });

  it('Copia e Cola leva ao pagamento por código e o voltar retorna ao Copia e Cola', async () => {
    await enter();
    click('Pix');
    fireEvent.click(within(screen.getByRole('navigation', { name: 'Atalhos Pix' })).getByRole('button', { name: 'Pix Copia e Cola' }));
    fireEvent.change(screen.getByLabelText('Código Pix'), {
      target: { value: `NIMBO-PIX|1|EMAIL|${RECIPIENT.key}|${KEY_ID}|1050` },
    });
    click('Continuar');
    expect(await screen.findByText('Tomás Cúmulo')).toBeTruthy();
    expect(title()).toBe('Pagar com código');
    expect((screen.getByPlaceholderText('0,00') as HTMLInputElement).value).toBe('10,50');
    // Nada foi enviado: só consultas.
    expect(mutations().map(([url]) => url)).toEqual(['/api/accounts']);

    back();
    expect(title()).toBe('Pix Copia e Cola');
    back();
    expect(title()).toBe('Pix');
  });

  it('sugestão da área Pix abre a transferência já consultada', async () => {
    localStorage.setItem('nimbo.pixContacts', JSON.stringify([{ name: 'Tomás Cúmulo', keyType: 'EMAIL', key: RECIPIENT.key }]));
    await enter();
    click('Pix');
    click(/Tomás Cúmulo/);
    expect(await screen.findByPlaceholderText('0,00')).toBeTruthy();
    back();
    // Do valor volta para a busca; dela, para a área Pix.
    expect(screen.getByLabelText('Chave Pix do destinatário')).toBeTruthy();
    back();
    expect(title()).toBe('Pix');
  });
});
