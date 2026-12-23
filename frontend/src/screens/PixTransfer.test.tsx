// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { PixTransfer } from './PixTransfer';

const ME = '11111111-1111-4111-8111-111111111111';
const KEY_ID = '44444444-4444-4444-8444-444444444444';
const RECIPIENT = { keyId: KEY_ID, holderName: 'Tomás Cúmulo', keyType: 'EMAIL', key: 'tomas.4821@nimbo.test' };

let fetchMock: ReturnType<typeof vi.fn>;

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

const problem = (status: number, code: string) => json(status, { status, code, detail: '' });

function sent(amountCents: number, balanceAfterCents: number, description: string | null = null) {
  return {
    transactionId: '33333333-3333-4333-8333-333333333333',
    type: 'TRANSFER_OUT',
    amountCents,
    balanceAfterCents,
    counterpartyAccountId: '22222222-2222-4222-8222-222222222222',
    timestamp: '2026-12-22T15:00:00Z',
    counterpartyName: RECIPIENT.holderName,
    pixKeyType: RECIPIENT.keyType,
    pixKey: RECIPIENT.key,
    description,
  };
}

function setup(balanceCents = 5000) {
  const onSettled = vi.fn();
  render(<PixTransfer accountId={ME} balanceCents={balanceCents} onSettled={onSettled} onExit={vi.fn()} />);
  return { onSettled };
}

const typeKey = (value: string) =>
  fireEvent.change(screen.getByLabelText('Chave Pix do destinatário'), { target: { value } });
const search = () => fireEvent.click(screen.getByRole('button', { name: 'Buscar destinatário' }));
const fill = (amount: string) => fireEvent.change(screen.getByPlaceholderText('0,00'), { target: { value: amount } });
const next = () => fireEvent.click(screen.getByRole('button', { name: 'Continuar' }));
const calls = (fragment: string) => fetchMock.mock.calls.filter(([url]) => String(url).includes(fragment));

beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal('fetch', fetchMock);
  localStorage.clear();
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe('Pix', () => {
  it('não usa ID de conta: o destino é uma chave', () => {
    setup();
    expect(screen.queryByPlaceholderText(/xxxxxxxx-xxxx/)).toBeNull();
    expect(screen.getByLabelText('Chave Pix do destinatário')).toBeTruthy();
  });

  it('identifica o tipo da chave enquanto digita e valida antes de consultar', () => {
    setup();
    search();
    expect(screen.getByText('Informe uma chave Pix.')).toBeTruthy();

    typeKey('Tomas@Nimbo.test');
    expect(screen.getByText('Tipo identificado: E-mail')).toBeTruthy();
    typeKey('123.456.789-09');
    expect(screen.getByText('Tipo identificado: CPF')).toBeTruthy();
    typeKey('+55 11 98765-4321');
    expect(screen.getByText('Tipo identificado: Celular')).toBeTruthy();

    typeKey('tomas@gmail.com');
    search();
    expect(screen.getByText(/E-mails reais não são aceitos/)).toBeTruthy();
    typeKey('qualquer coisa');
    search();
    expect(screen.getByText(/Formato não reconhecido/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('pede o tipo quando 11 dígitos podem ser CPF ou celular', async () => {
    fetchMock.mockResolvedValue(json(200, { keyId: KEY_ID, holderName: 'Lia Cirro', keyType: 'PHONE', key: '+5511900000083' }));
    setup();
    typeKey('11900000083');
    search();
    expect(screen.getByText(/podem ser um CPF ou um celular/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('radio', { name: 'Celular' }));
    search();
    expect(await screen.findByText('Lia Cirro')).toBeTruthy();
    expect(calls('/pix/recipient')[0][0]).toBe(
      `/api/accounts/${ME}/pix/recipient?key=%2B5511900000083&type=PHONE`,
    );
  });

  it('consulta, revisa nome, chave, valor e descrição e envia uma única vez', async () => {
    let finish!: (r: Response) => void;
    fetchMock.mockImplementation(async (url: string) => {
      if (url.includes('/pix/recipient')) return json(200, RECIPIENT);
      return new Promise<Response>((resolve) => (finish = resolve));
    });
    const { onSettled } = setup();

    typeKey(' Tomas.4821@NIMBO.test ');
    search();
    expect(await screen.findByText('Tomás Cúmulo')).toBeTruthy();
    expect(calls('/pix/recipient')[0][0]).toContain('key=tomas.4821%40nimbo.test&type=EMAIL');

    fill('12,5');
    fireEvent.change(screen.getByLabelText('Descrição (opcional)'), { target: { value: '  Almoço de sexta ' } });
    next();

    expect(screen.getByText('Revise antes de confirmar')).toBeTruthy();
    expect(screen.getByText('Tomás Cúmulo')).toBeTruthy();
    expect(screen.getByText('E-mail')).toBeTruthy();
    expect(screen.getByText('tomas.4821@nimbo.test')).toBeTruthy();
    expect(screen.getByText('R$ 12,50')).toBeTruthy();
    expect(screen.getByText('Almoço de sexta')).toBeTruthy();
    expect(screen.getByText('R$ 37,50')).toBeTruthy();

    const confirm = screen.getByRole('button', { name: 'Confirmar Pix' });
    fireEvent.click(confirm);
    fireEvent.click(confirm);
    expect(calls('/pix/transfers')).toHaveLength(1);
    expect(JSON.parse(calls('/pix/transfers')[0][1].body)).toEqual({
      key: 'tomas.4821@nimbo.test',
      keyType: 'EMAIL',
      keyId: KEY_ID,
      amountCents: 1250,
      description: 'Almoço de sexta',
    });

    finish(json(200, sent(1250, 3750, 'Almoço de sexta')));
    expect(await screen.findByText('Pix enviado')).toBeTruthy();
    expect(screen.getByText('Tomás Cúmulo')).toBeTruthy();
    expect(screen.getByText('R$ 37,50')).toBeTruthy();
    expect(onSettled).toHaveBeenCalledOnce();
  });

  it('não envia acima do saldo nem valor inválido', async () => {
    fetchMock.mockResolvedValue(json(200, RECIPIENT));
    setup(5000);
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText('Tomás Cúmulo');

    fill('50,01');
    next();
    expect(screen.getByText(/Saldo insuficiente\. Disponível: R\$ 50,00/)).toBeTruthy();
    fill('0');
    next();
    expect(screen.getByText(/maior que zero/)).toBeTruthy();
    expect(calls('/pix/transfers')).toHaveLength(0);
  });

  it('explica chave inexistente e chave da própria conta', async () => {
    setup();
    fetchMock.mockResolvedValueOnce(problem(404, 'PIX_KEY_NOT_FOUND'));
    typeKey('ninguem@nimbo.test');
    search();
    expect(await screen.findByText(/Nenhuma conta usa essa chave/)).toBeTruthy();

    fetchMock.mockResolvedValueOnce(problem(422, 'SELF_TRANSFER'));
    typeKey('eu@nimbo.test');
    search();
    expect(await screen.findByText('Essa chave é da sua própria conta.')).toBeTruthy();
    expect(calls('/pix/transfers')).toHaveLength(0);
  });

  it('mostra a recusa da API e volta ao valor sem reenviar', async () => {
    fetchMock.mockImplementation(async (url: string) =>
      url.includes('/pix/recipient') ? json(200, RECIPIENT) : problem(422, 'INSUFFICIENT_FUNDS'),
    );
    setup();
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText('Tomás Cúmulo');
    fill('20');
    next();
    fireEvent.click(screen.getByRole('button', { name: 'Confirmar Pix' }));

    expect(await screen.findByText('Operação não concluída')).toBeTruthy();
    expect(screen.getByText('Saldo insuficiente para esta operação.')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Revisar e tentar de novo' }));
    expect((screen.getByPlaceholderText('0,00') as HTMLInputElement).value).toBe('20,00');
    expect(calls('/pix/transfers')).toHaveLength(1);
  });

  // Chave removida e recadastrada entre a consulta e a confirmação: nada é enviado, a tela volta à
  // busca e só a nova consulta (com o titular atual e outro keyId) libera a confirmação.
  it.each([
    ['por outra conta', 'Caio Neblina'],
    ['pela mesma conta', RECIPIENT.holderName],
  ])('chave recadastrada %s exige nova consulta antes de enviar', async (_case, newHolder) => {
    const NEW_KEY_ID = '55555555-5555-4555-8555-555555555555';
    const lookups = [RECIPIENT, { ...RECIPIENT, keyId: NEW_KEY_ID, holderName: newHolder }];
    const transfers = [problem(409, 'PIX_KEY_CHANGED'), json(200, sent(2000, 3000))];
    fetchMock.mockImplementation(async (url: string) =>
      url.includes('/pix/recipient') ? json(200, lookups.shift()) : transfers.shift(),
    );
    setup();
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText('Tomás Cúmulo');
    fill('20');
    next();
    fireEvent.click(screen.getByRole('button', { name: 'Confirmar Pix' }));

    expect(await screen.findByText('Operação não concluída')).toBeTruthy();
    expect(screen.getByText(/removida ou recadastrada depois da consulta\. Nada foi enviado/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Revisar e tentar de novo' }));

    // Volta à busca com a chave preenchida; o destinatário antigo foi descartado.
    expect((screen.getByLabelText('Chave Pix do destinatário') as HTMLInputElement).value).toBe(RECIPIENT.key);
    expect(screen.queryByRole('button', { name: 'Confirmar Pix' })).toBeNull();
    expect(calls('/pix/transfers')).toHaveLength(1);

    search();
    expect(await screen.findByText(newHolder)).toBeTruthy();
    expect((screen.getByPlaceholderText('0,00') as HTMLInputElement).value).toBe('20,00');
    next();
    expect(screen.getByText('Revise antes de confirmar')).toBeTruthy();
    expect(screen.getByText(newHolder)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Confirmar Pix' }));

    expect(await screen.findByText('Pix enviado')).toBeTruthy();
    const bodies = calls('/pix/transfers').map(([, init]) => JSON.parse(init.body).keyId);
    expect(bodies).toEqual([KEY_ID, NEW_KEY_ID]);
  });

  it('pede nova consulta quando o servidor não recebe o keyId', async () => {
    fetchMock.mockImplementation(async (url: string) =>
      url.includes('/pix/recipient') ? json(200, RECIPIENT) : problem(400, 'PIX_KEY_ID_REQUIRED'),
    );
    setup();
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText('Tomás Cúmulo');
    fill('20');
    next();
    fireEvent.click(screen.getByRole('button', { name: 'Confirmar Pix' }));

    expect(await screen.findByText(/Faltou a consulta do destinatário\. Nada foi enviado/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Revisar e tentar de novo' }));
    expect(screen.getByRole('button', { name: 'Buscar destinatário' })).toBeTruthy();
    expect(calls('/pix/transfers')).toHaveLength(1);
  });

  it('cria destinatário de exemplo, lembra dele e já o consulta', async () => {
    fetchMock.mockImplementation(async (url: string) => {
      if (url === '/api/pix/demo-recipients') {
        return json(201, {
          holderName: RECIPIENT.holderName,
          keys: [
            { keyId: 'k1', type: 'EMAIL', value: RECIPIENT.key, createdAt: '2026-12-22T15:00:00Z' },
            { keyId: 'k2', type: 'RANDOM', value: '56dbb96e-b8ce-4cf8-a540-88bef44d51de', createdAt: '' },
          ],
        });
      }
      return json(200, RECIPIENT);
    });
    setup();

    fireEvent.click(screen.getByRole('button', { name: /Criar destinatário de exemplo/ }));
    expect(await screen.findByText('Trocar')).toBeTruthy();
    expect(JSON.parse(localStorage.getItem('nimbo.pixContacts')!)).toEqual([
      { name: RECIPIENT.holderName, keyType: 'EMAIL', key: RECIPIENT.key },
    ]);
    expect(calls('/pix/recipient')).toHaveLength(1);
  });

  it('remove da lista o exemplo que o servidor não conhece mais', async () => {
    localStorage.setItem('nimbo.pixContacts', JSON.stringify([{ name: 'Nina Brisa', keyType: 'EMAIL', key: 'nina@nimbo.test' }]));
    fetchMock.mockResolvedValue(problem(404, 'PIX_KEY_NOT_FOUND'));
    setup();

    fireEvent.click(screen.getByRole('button', { name: /Nina Brisa/ }));
    expect(await screen.findByText(/não existe mais no servidor/)).toBeTruthy();
    await waitFor(() => expect(screen.queryByRole('button', { name: /Nina Brisa/ })).toBeNull());
    expect(JSON.parse(localStorage.getItem('nimbo.pixContacts')!)).toEqual([]);
  });
});
