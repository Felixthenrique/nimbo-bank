// @vitest-environment jsdom
import {
  act,
  configure,
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PixTransfer } from "./PixTransfer";
import { withCsrf } from "../testing/csrf";

// A tela de processamento dura pelo menos 3 segundos, mesmo com a API rápida.
configure({ asyncUtilTimeout: 4_500 });
vi.setConfig({ testTimeout: 12_000 });

const ME = "11111111-1111-4111-8111-111111111111";
const KEY_ID = "44444444-4444-4444-8444-444444444444";
const RECIPIENT = {
  keyId: KEY_ID,
  holderName: "Tomás Cúmulo",
  keyType: "EMAIL",
  key: "tomas.4821@nimbo.test",
};

// eslint-disable-next-line @typescript-eslint/no-explicit-any -- os testes leem corpo e headers livremente
let fetchMock: ReturnType<typeof vi.fn<(url: string, init?: any) => any>>;

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

const problem = (status: number, code: string) =>
  json(status, { status, code, detail: "" });

function sent(
  amountCents: number,
  balanceAfterCents: number,
  description: string | null = null,
) {
  return {
    transactionId: "33333333-3333-4333-8333-333333333333",
    type: "TRANSFER_OUT",
    amountCents,
    balanceAfterCents,
    counterpartyAccountId: "22222222-2222-4222-8222-222222222222",
    timestamp: "2026-12-22T15:00:00Z",
    counterpartyName: RECIPIENT.holderName,
    pixKeyType: RECIPIENT.keyType,
    pixKey: RECIPIENT.key,
    description,
  };
}

function setup(
  balanceCents = 5000,
  start?: Parameters<typeof PixTransfer>[0]["start"],
) {
  const onSettled = vi.fn();
  const onBack = vi.fn();
  render(
    <PixTransfer
      accountId={ME}
      balanceCents={balanceCents}
      onSettled={onSettled}
      onExit={vi.fn()}
      onBack={onBack}
      start={start}
    />,
  );
  return { onSettled, onBack };
}

const typeKey = (value: string) =>
  fireEvent.change(screen.getByLabelText("Chave Pix do destinatário"), {
    target: { value },
  });
const search = () =>
  fireEvent.click(screen.getByRole("button", { name: "Buscar destinatário" }));
const fill = (amount: string) =>
  fireEvent.change(screen.getByPlaceholderText("0,00"), {
    target: { value: amount },
  });
const next = () =>
  fireEvent.click(screen.getByRole("button", { name: "Continuar" }));
const calls = (fragment: string) =>
  fetchMock.mock.calls.filter(([url]) => String(url).includes(fragment));

// PIN fictício dos testes. As rotas /security são respondidas à parte, como faria o servidor,
// para que fetchMock continue vendo só consultas e envios de Pix.
const PIN = "246810";
let security: {
  pinConfigured: boolean;
  pinLocked: boolean;
  retryAfterSeconds: null;
  remainingAttempts: number;
  device: { enabled: boolean; rpId: string; credentials: unknown[] };
};
let authorizations: unknown[];
let issued = 0;

function securityRoute(url: string, init?: RequestInit): Response | null {
  if (!url.includes("/security")) return null;
  const body = init?.body ? JSON.parse(String(init.body)) : {};
  if (url.endsWith("/security")) return json(200, security);
  if (url.endsWith("/security/pin")) {
    security = { ...security, pinConfigured: true };
    return json(201, security);
  }
  if (url.endsWith("/security/authorizations")) {
    authorizations.push(body);
    if (!security.pinConfigured) return problem(409, "PIN_NOT_CONFIGURED");
    if (body.pin !== PIN)
      return json(403, {
        status: 403,
        code: "PIN_INCORRECT",
        remainingAttempts: 4,
        detail: "",
      });
    return json(201, {
      token: `tok-${++issued}`,
      expiresAt: "2026-12-23T12:02:00Z",
      method: "PIN",
    });
  }
  return problem(404, "NOT_FOUND");
}

const typePin = (pin: string, label = "PIN de movimentação") =>
  fireEvent.change(screen.getByLabelText(label), { target: { value: pin } });

// Da revisão até o envio: continuar, digitar o PIN e confirmar explicitamente.
async function confirmPix(pin = PIN) {
  next();
  await screen.findByLabelText("PIN de movimentação");
  typePin(pin);
  fireEvent.click(screen.getByRole("button", { name: "Confirmar Pix" }));
}

beforeEach(() => {
  fetchMock = vi.fn();
  security = {
    pinConfigured: true,
    pinLocked: false,
    retryAfterSeconds: null,
    remainingAttempts: 5,
    device: { enabled: true, rpId: "localhost", credentials: [] },
  };
  authorizations = [];
  issued = 0;
  vi.stubGlobal(
    "fetch",
    withCsrf(
      async (url: string, init?: RequestInit) =>
        securityRoute(url, init) ?? fetchMock(url, init),
    ),
  );
  localStorage.clear();
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("Pix", () => {
  it("não usa ID de conta: o destino é uma chave", () => {
    setup();
    expect(screen.queryByPlaceholderText(/xxxxxxxx-xxxx/)).toBeNull();
    expect(screen.getByLabelText("Chave Pix do destinatário")).toBeTruthy();
  });

  it("identifica o tipo da chave enquanto digita e valida antes de consultar", () => {
    setup();
    search();
    expect(screen.getByText("Informe uma chave Pix.")).toBeTruthy();

    typeKey("Tomas@Nimbo.test");
    expect(screen.getByText("Tipo identificado: E-mail")).toBeTruthy();
    typeKey("123.456.789-09");
    expect(screen.getByText("Tipo identificado: CPF")).toBeTruthy();
    typeKey("+55 11 98765-4321");
    expect(screen.getByText("Tipo identificado: Celular")).toBeTruthy();

    typeKey("tomas@gmail.com");
    search();
    expect(screen.getByText(/E-mails reais não são aceitos/)).toBeTruthy();
    typeKey("qualquer coisa");
    search();
    expect(screen.getByText(/Formato não reconhecido/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("pede o tipo quando 11 dígitos podem ser CPF ou celular", async () => {
    fetchMock.mockResolvedValue(
      json(200, {
        keyId: KEY_ID,
        holderName: "Lia Cirro",
        keyType: "PHONE",
        key: "+5511900000083",
      }),
    );
    setup();
    typeKey("11900000083");
    search();
    expect(screen.getByText(/podem ser um CPF ou um celular/)).toBeTruthy();
    expect(fetchMock).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole("radio", { name: "Celular" }));
    search();
    expect(await screen.findByText("Lia Cirro")).toBeTruthy();
    expect(calls("/pix/recipient")[0][0]).toBe(
      `/api/accounts/${ME}/pix/recipient?key=%2B5511900000083&type=PHONE`,
    );
  });

  it("consulta, revisa nome, chave, valor e descrição e envia uma única vez", async () => {
    let finish!: (r: Response) => void;
    fetchMock.mockImplementation(async (url: string) => {
      if (url.includes("/pix/recipient")) return json(200, RECIPIENT);
      return new Promise<Response>((resolve) => (finish = resolve));
    });
    const { onSettled } = setup();

    typeKey(" Tomas.4821@NIMBO.test ");
    search();
    expect(await screen.findByText("Tomás Cúmulo")).toBeTruthy();
    expect(calls("/pix/recipient")[0][0]).toContain(
      "key=tomas.4821%40nimbo.test&type=EMAIL",
    );

    fill("12,50");
    fireEvent.change(screen.getByLabelText("Descrição (opcional)"), {
      target: { value: "  Almoço de sexta " },
    });
    next();

    expect(screen.getByText("Revise antes de confirmar")).toBeTruthy();
    expect(screen.getByText("Tomás Cúmulo")).toBeTruthy();
    expect(screen.getByText("E-mail")).toBeTruthy();
    expect(screen.getByText("tomas.4821@nimbo.test")).toBeTruthy();
    expect(screen.getByText("R$ 12,50")).toBeTruthy();
    expect(screen.getByText("Almoço de sexta")).toBeTruthy();
    expect(screen.getByText("R$ 37,50")).toBeTruthy();

    // Revisão → tela de confirmação com PIN; nada é enviado antes do PIN.
    next();
    expect(await screen.findByText("Confirme o Pix")).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(0);
    typePin(PIN);
    const confirm = screen.getByRole("button", { name: "Confirmar Pix" });
    const startedAt = performance.now();
    fireEvent.click(confirm);
    fireEvent.click(confirm);
    await waitFor(() => expect(calls("/pix/transfers")).toHaveLength(1));
    // Uma autorização, presa ao mesmo conteúdo enviado, e o token só no header.
    expect(authorizations).toHaveLength(1);
    expect(authorizations[0]).toEqual({
      pin: PIN,
      operation: {
        type: "PIX",
        key: "tomas.4821@nimbo.test",
        keyType: "EMAIL",
        keyId: KEY_ID,
        amountCents: 1250,
        description: "Almoço de sexta",
      },
    });
    expect(calls("/pix/transfers")[0][1].headers["X-Nimbo-Authorization"]).toBe(
      "tok-1",
    );
    expect(String(calls("/pix/transfers")[0][0])).not.toContain("tok-1");
    expect(JSON.parse(calls("/pix/transfers")[0][1].body)).toEqual({
      key: "tomas.4821@nimbo.test",
      keyType: "EMAIL",
      keyId: KEY_ID,
      amountCents: 1250,
      description: "Almoço de sexta",
    });

    expect(screen.getByText("Enviando Pix")).toBeTruthy();
    expect(
      document.querySelector(".processing-screen .mascot--calm"),
    ).toBeTruthy();
    expect(document.querySelector(".mascot--happy, .mascot--sad")).toBeNull();
    expect(screen.queryByText("Pix enviado")).toBeNull();
    finish(json(200, sent(1250, 3750, "Almoço de sexta")));
    expect(await screen.findByText("Pix enviado")).toBeTruthy();
    expect(
      document.querySelector(".result--success .mascot--happy"),
    ).toBeTruthy();
    expect(performance.now() - startedAt).toBeGreaterThanOrEqual(3_000);
    expect(screen.getByText("Tomás Cúmulo")).toBeTruthy();
    expect(screen.getByText("R$ 37,50")).toBeTruthy();
    expect(onSettled).toHaveBeenCalledOnce();
  });

  it("respeita a preferência de ocultar o saldo durante a transferência", async () => {
    localStorage.setItem("nimbo.hideBalance", "1");
    fetchMock.mockResolvedValue(json(200, RECIPIENT));
    setup(5000);
    expect(screen.queryByText(/Saldo disponível/)).toBeNull();
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText("Tomás Cúmulo");
    expect(screen.queryByText(/Saldo disponível/)).toBeNull();
    fill("50,01");
    next();
    expect(screen.getByText("Saldo insuficiente.")).toBeTruthy();
    fill("20,00");
    next();
    expect(screen.queryByText("Saldo após a operação")).toBeNull();
    expect(screen.queryByText("R$ 30,00")).toBeNull();
  });

  it("não envia acima do saldo nem valor inválido", async () => {
    fetchMock.mockResolvedValue(json(200, RECIPIENT));
    setup(5000);
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText("Tomás Cúmulo");

    fill("50,01");
    next();
    expect(
      screen.getByText(/Saldo insuficiente\. Disponível: R\$ 50,00/),
    ).toBeTruthy();
    fill("0");
    next();
    expect(screen.getByText(/maior que zero/)).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(0);
  });

  it("explica chave inexistente e chave da própria conta", async () => {
    setup();
    fetchMock.mockResolvedValueOnce(problem(404, "PIX_KEY_NOT_FOUND"));
    typeKey("ninguem@nimbo.test");
    search();
    expect(
      await screen.findByText(/Nenhuma conta usa essa chave/),
    ).toBeTruthy();

    fetchMock.mockResolvedValueOnce(problem(422, "SELF_TRANSFER"));
    typeKey("eu@nimbo.test");
    search();
    expect(
      await screen.findByText("Essa chave é da sua própria conta."),
    ).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(0);
  });

  it("mostra a recusa da API e volta ao valor sem reenviar", async () => {
    fetchMock.mockImplementation(async (url: string) =>
      url.includes("/pix/recipient")
        ? json(200, RECIPIENT)
        : problem(422, "INSUFFICIENT_FUNDS"),
    );
    setup();
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText("Tomás Cúmulo");
    fill("20,00");
    next();
    await confirmPix();

    expect(await screen.findByText("Operação não concluída")).toBeTruthy();
    expect(
      document.querySelector(".result--failure .mascot--sad"),
    ).toBeTruthy();
    expect(
      screen.getByText("Saldo insuficiente para esta operação."),
    ).toBeTruthy();
    fireEvent.click(
      screen.getByRole("button", { name: "Revisar e tentar de novo" }),
    );
    expect(
      (screen.getByPlaceholderText("0,00") as HTMLInputElement).value,
    ).toBe("20,00");
    expect(calls("/pix/transfers")).toHaveLength(1);
  });

  // Chave removida e recadastrada entre a consulta e a confirmação: nada é enviado, a tela volta à
  // busca e só a nova consulta (com o titular atual e outro keyId) libera a confirmação.
  it.each([
    ["por outra conta", "Caio Neblina"],
    ["pela mesma conta", RECIPIENT.holderName],
  ])(
    "chave recadastrada %s exige nova consulta antes de enviar",
    async (_case, newHolder) => {
      const NEW_KEY_ID = "55555555-5555-4555-8555-555555555555";
      const lookups = [
        RECIPIENT,
        { ...RECIPIENT, keyId: NEW_KEY_ID, holderName: newHolder },
      ];
      const transfers = [
        problem(409, "PIX_KEY_CHANGED"),
        json(200, sent(2000, 3000)),
      ];
      fetchMock.mockImplementation(async (url: string) =>
        url.includes("/pix/recipient")
          ? json(200, lookups.shift())
          : transfers.shift(),
      );
      setup();
      typeKey(RECIPIENT.key);
      search();
      await screen.findByText("Tomás Cúmulo");
      fill("20,00");
      next();
      await confirmPix();

      expect(await screen.findByText("Operação não concluída")).toBeTruthy();
      expect(
        screen.getByText(
          /removida ou recadastrada depois da consulta\. Nada foi enviado/,
        ),
      ).toBeTruthy();
      fireEvent.click(
        screen.getByRole("button", { name: "Revisar e tentar de novo" }),
      );

      // Volta à busca com a chave preenchida; o destinatário antigo foi descartado.
      expect(
        (screen.getByLabelText("Chave Pix do destinatário") as HTMLInputElement)
          .value,
      ).toBe(RECIPIENT.key);
      expect(
        screen.queryByRole("button", { name: "Confirmar Pix" }),
      ).toBeNull();
      expect(calls("/pix/transfers")).toHaveLength(1);

      search();
      expect(await screen.findByText(newHolder)).toBeTruthy();
      expect(
        (screen.getByPlaceholderText("0,00") as HTMLInputElement).value,
      ).toBe("20,00");
      next();
      expect(screen.getByText("Revise antes de confirmar")).toBeTruthy();
      expect(screen.getByText(newHolder)).toBeTruthy();
      await confirmPix();

      expect(await screen.findByText("Pix enviado")).toBeTruthy();
      const bodies = calls("/pix/transfers").map(
        ([, init]) => JSON.parse(init.body).keyId,
      );
      expect(bodies).toEqual([KEY_ID, NEW_KEY_ID]);
    },
  );

  it("pede nova consulta quando o servidor não recebe o keyId", async () => {
    fetchMock.mockImplementation(async (url: string) =>
      url.includes("/pix/recipient")
        ? json(200, RECIPIENT)
        : problem(400, "PIX_KEY_ID_REQUIRED"),
    );
    setup();
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText("Tomás Cúmulo");
    fill("20,00");
    next();
    await confirmPix();

    expect(
      await screen.findByText(
        /Faltou a consulta do destinatário\. Nada foi enviado/,
      ),
    ).toBeTruthy();
    fireEvent.click(
      screen.getByRole("button", { name: "Revisar e tentar de novo" }),
    );
    expect(
      screen.getByRole("button", { name: "Buscar destinatário" }),
    ).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(1);
  });

  it("cria destinatário de exemplo, lembra dele e já o consulta", async () => {
    fetchMock.mockImplementation(async (url: string) => {
      if (url === "/api/pix/demo-recipients") {
        return json(201, {
          holderName: RECIPIENT.holderName,
          keys: [
            {
              keyId: "k1",
              type: "EMAIL",
              value: RECIPIENT.key,
              createdAt: "2026-12-22T15:00:00Z",
            },
            {
              keyId: "k2",
              type: "RANDOM",
              value: "56dbb96e-b8ce-4cf8-a540-88bef44d51de",
              createdAt: "",
            },
          ],
        });
      }
      return json(200, RECIPIENT);
    });
    setup();

    fireEvent.click(
      screen.getByRole("button", { name: /Criar destinatário de exemplo/ }),
    );
    expect(await screen.findByText("Trocar")).toBeTruthy();
    expect(
      JSON.parse(localStorage.getItem(`nimbo.pixContacts.${ME}`)!),
    ).toEqual([
      { name: RECIPIENT.holderName, keyType: "EMAIL", key: RECIPIENT.key },
    ]);
    expect(calls("/pix/recipient")).toHaveLength(1);
  });

  it("remove da lista o exemplo que o servidor não conhece mais", async () => {
    localStorage.setItem(
      `nimbo.pixContacts.${ME}`,
      JSON.stringify([
        { name: "Nina Brisa", keyType: "EMAIL", key: "nina@nimbo.test" },
      ]),
    );
    fetchMock.mockResolvedValue(problem(404, "PIX_KEY_NOT_FOUND"));
    setup();

    fireEvent.click(screen.getByRole("button", { name: /Nina Brisa/ }));
    expect(await screen.findByText(/não existe mais no servidor/)).toBeTruthy();
    await waitFor(() =>
      expect(screen.queryByRole("button", { name: /Nina Brisa/ })).toBeNull(),
    );
    expect(
      JSON.parse(localStorage.getItem(`nimbo.pixContacts.${ME}`)!),
    ).toEqual([]);
  });

  it("começa por um destinatário de exemplo vindo da área Pix", async () => {
    fetchMock.mockResolvedValue(json(200, RECIPIENT));
    setup(5000, {
      contact: {
        name: RECIPIENT.holderName,
        keyType: "EMAIL",
        key: RECIPIENT.key,
      },
    });
    expect(await screen.findByText("Tomás Cúmulo")).toBeTruthy();
    expect(calls("/pix/recipient")).toHaveLength(1);
    expect(calls("/pix/transfers")).toHaveLength(0);
  });

  it("volta para a tela de origem a partir da busca", () => {
    const { onBack } = setup();
    fireEvent.click(screen.getByRole("button", { name: "Voltar" }));
    expect(onBack).toHaveBeenCalledOnce();
  });
});

describe("Pix por código do Nimbo", () => {
  const code = {
    keyType: "EMAIL" as const,
    key: RECIPIENT.key,
    keyId: KEY_ID,
    amountCents: 1999,
  };

  it("consulta o destinatário atual, trava o valor com centavos e só envia após revisar e confirmar", async () => {
    fetchMock.mockImplementation(async (url: string) =>
      url.includes("/pix/recipient")
        ? json(200, RECIPIENT)
        : json(200, sent(1999, 3001)),
    );
    setup(5000, { code });

    // O nome vem da API, não do código.
    expect(await screen.findByText("Tomás Cúmulo")).toBeTruthy();
    expect(calls("/pix/recipient")[0][0]).toBe(
      `/api/accounts/${ME}/pix/recipient?key=tomas.4821%40nimbo.test&type=EMAIL`,
    );
    const amount = screen.getByPlaceholderText("0,00") as HTMLInputElement;
    expect(amount.value).toBe("19,99");
    expect(amount.readOnly).toBe(true);
    expect(
      screen.getByText("Valor definido por quem gerou o código."),
    ).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Trocar" })).toBeNull();
    expect(calls("/pix/transfers")).toHaveLength(0);

    next();
    expect(screen.getByText("Revise antes de confirmar")).toBeTruthy();
    expect(screen.getByText("R$ 19,99")).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(0);

    await confirmPix();
    expect(await screen.findByText("Pix enviado")).toBeTruthy();
    expect(JSON.parse(calls("/pix/transfers")[0][1].body)).toEqual({
      key: RECIPIENT.key,
      keyType: "EMAIL",
      keyId: KEY_ID,
      amountCents: 1999,
    });
  });

  it("sem valor no código, quem paga digita o valor", async () => {
    fetchMock.mockResolvedValue(json(200, RECIPIENT));
    setup(5000, { code: { ...code, amountCents: null } });
    await screen.findByText("Tomás Cúmulo");
    const amount = screen.getByPlaceholderText("0,00") as HTMLInputElement;
    expect(amount.value).toBe("");
    expect(amount.readOnly).toBe(false);
  });

  it("valor do código acima do saldo não segue para a revisão", async () => {
    fetchMock.mockResolvedValue(json(200, RECIPIENT));
    setup(1000, { code });
    await screen.findByText("Tomás Cúmulo");
    expect(
      screen.getByText(/Saldo insuficiente\. Disponível: R\$ 10,00/),
    ).toBeTruthy();
    next();
    expect(screen.queryByText("Revise antes de confirmar")).toBeNull();
  });

  it.each([
    [
      "recadastrada (outro keyId)",
      () =>
        json(200, {
          ...RECIPIENT,
          keyId: "55555555-5555-4555-8555-555555555555",
          holderName: "Caio Neblina",
        }),
    ],
    ["removida", () => problem(404, "PIX_KEY_NOT_FOUND")],
  ])(
    "recusa código de chave %s sem mostrar o novo titular",
    async (_case, response) => {
      fetchMock.mockImplementation(async () => response());
      const { onBack } = setup(5000, { code });

      expect(await screen.findByText(/Esse código não vale mais/)).toBeTruthy();
      expect(screen.queryByText("Caio Neblina")).toBeNull();
      expect(screen.queryByPlaceholderText("0,00")).toBeNull();
      expect(screen.queryByLabelText("Chave Pix do destinatário")).toBeNull();
      expect(calls("/pix/transfers")).toHaveLength(0);
      // O botão principal da tela, além da seta da barra superior.
      const buttons = screen.getAllByRole("button", { name: "Voltar" });
      expect(buttons).toHaveLength(2);
      fireEvent.click(buttons[1]);
      expect(onBack).toHaveBeenCalledOnce();
    },
  );

  it("recusa código da própria conta", async () => {
    fetchMock.mockResolvedValue(problem(422, "SELF_TRANSFER"));
    setup(5000, { code });
    expect(
      await screen.findByText(
        "Esse código é de uma chave da sua própria conta.",
      ),
    ).toBeTruthy();
  });

  it("chave recadastrada entre a revisão e a confirmação invalida o código", async () => {
    fetchMock.mockImplementation(async (url: string) =>
      url.includes("/pix/recipient")
        ? json(200, RECIPIENT)
        : problem(409, "PIX_KEY_CHANGED"),
    );
    setup(5000, { code });
    await screen.findByText("Tomás Cúmulo");
    next();
    await confirmPix();
    expect(await screen.findByText("Operação não concluída")).toBeTruthy();
    fireEvent.click(
      screen.getByRole("button", { name: "Revisar e tentar de novo" }),
    );
    expect(screen.getByText(/Esse código não vale mais/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Confirmar Pix" })).toBeNull();
    expect(calls("/pix/transfers")).toHaveLength(1);
  });

  it("voltar do valor sai do fluxo, sem abrir a busca por chave", async () => {
    fetchMock.mockResolvedValue(json(200, RECIPIENT));
    const { onBack } = setup(5000, { code });
    await screen.findByText("Tomás Cúmulo");
    fireEvent.click(screen.getByRole("button", { name: "Voltar" }));
    expect(onBack).toHaveBeenCalledOnce();
  });
});

describe("Confirmação do Pix", () => {
  async function toConfirm() {
    fetchMock.mockImplementation(async (url: string) =>
      url.includes("/pix/recipient")
        ? json(200, RECIPIENT)
        : json(200, sent(2000, 3000)),
    );
    const view = setup();
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText("Tomás Cúmulo");
    fill("20,00");
    next();
    next();
    return view;
  }

  it("PIN incorreto fica na tela, limpa o campo e não envia", async () => {
    await toConfirm();
    await screen.findByLabelText("PIN de movimentação");
    typePin("975310");
    fireEvent.click(screen.getByRole("button", { name: "Confirmar Pix" }));
    expect(
      await screen.findByText("PIN incorreto. Restam 4 tentativas."),
    ).toBeTruthy();
    expect(
      (screen.getByLabelText("PIN de movimentação") as HTMLInputElement).value,
    ).toBe("");
    expect(screen.getByText("Confirme o Pix")).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(0);

    typePin(PIN);
    fireEvent.click(screen.getByRole("button", { name: "Confirmar Pix" }));
    expect(await screen.findByText("Pix enviado")).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(1);
  });

  it("PIN fica mascarado e aceita só 6 dígitos", async () => {
    await toConfirm();
    const input = (await screen.findByLabelText(
      "PIN de movimentação",
    )) as HTMLInputElement;
    expect(input.type).toBe("password");
    expect(input.inputMode).toBe("numeric");
    typePin("12a34567");
    expect(input.value).toBe("123456");
    expect(localStorage.length).toBe(0);
  });

  it("sem PIN, orienta o cadastro e só envia depois de confirmar explicitamente", async () => {
    security.pinConfigured = false;
    await toConfirm();
    expect(
      await screen.findByText("Cadastre seu PIN de movimentação"),
    ).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Novo PIN de movimentação"), {
      target: { value: "111111" },
    });
    fireEvent.change(screen.getByLabelText("Repita o PIN"), {
      target: { value: "111111" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Cadastrar PIN" }));
    expect(screen.getByText(/Evite dígitos repetidos/)).toBeTruthy();

    fireEvent.change(screen.getByLabelText("Novo PIN de movimentação"), {
      target: { value: PIN },
    });
    fireEvent.change(screen.getByLabelText("Repita o PIN"), {
      target: { value: PIN },
    });
    fireEvent.click(screen.getByRole("button", { name: "Cadastrar PIN" }));
    expect(
      await screen.findByText(/PIN cadastrado\. Digite o PIN para confirmar/),
    ).toBeTruthy();
    // Cadastrar não envia nada e não pede autorização sozinho.
    expect(calls("/pix/transfers")).toHaveLength(0);
    expect(authorizations).toHaveLength(0);
    expect(localStorage.length).toBe(0);

    typePin(PIN);
    fireEvent.click(screen.getByRole("button", { name: "Confirmar Pix" }));
    expect(await screen.findByText("Pix enviado")).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(1);
  });

  it("voltar da confirmação retorna à revisão sem enviar", async () => {
    await toConfirm();
    await screen.findByLabelText("PIN de movimentação");
    fireEvent.click(screen.getByRole("button", { name: "Voltar" }));
    expect(screen.getByText("Revise antes de confirmar")).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(0);
  });

  it("voltar enquanto o PIN é validado descarta o token que chegar depois", async () => {
    let finish!: (response: Response) => void;
    vi.stubGlobal(
      "fetch",
      withCsrf(async (url: string, init?: RequestInit) => {
        if (url.endsWith("/security/authorizations")) {
          return new Promise<Response>((resolve) => {
            finish = resolve;
          });
        }
        return securityRoute(url, init) ?? fetchMock(url, init);
      }),
    );
    await toConfirm();
    await screen.findByLabelText("PIN de movimentação");
    typePin(PIN);
    fireEvent.click(screen.getByRole("button", { name: "Confirmar Pix" }));
    expect(screen.getByText("Conferindo…")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Voltar" }));
    await act(async () =>
      finish(json(201, { token: "late-token", expiresAt: "", method: "PIN" })),
    );
    expect(screen.getByText("Revise antes de confirmar")).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(0);
  });

  it("consulta o Pix após perder a resposta e exibe o comprovante sem reenviar", async () => {
    let requestId: string | undefined;
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (url.includes("/pix/recipient")) return json(200, RECIPIENT);
      if (url.includes("/pix/transfers")) {
        requestId = (init?.headers as Record<string, string>)[
          "Idempotency-Key"
        ];
        throw new TypeError("Resposta perdida");
      }
      if (url.endsWith("/movements/" + requestId)) {
        return json(200, { status: "COMPLETED", receipt: sent(2000, 3000) });
      }
      throw new Error("Unexpected URL " + url);
    });
    setup();
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText("Tomás Cúmulo");
    fill("20,00");
    next();
    await confirmPix();
    expect(
      await screen.findByText("Não sabemos se a operação foi concluída"),
    ).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Consultar situação" }));
    expect(await screen.findByText("Pix enviado")).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(1);
    expect(calls("/movements/")).toHaveLength(1);
    expect(authorizations).toHaveLength(1);
    expect(
      localStorage.getItem(`nimbo.pendingPix.${ME}.${requestId}`),
    ).toBeNull();
  });

  it("autorização recusada no envio mostra falha sem repetir o Pix", async () => {
    fetchMock.mockImplementation(async (url: string) =>
      url.includes("/pix/recipient")
        ? json(200, RECIPIENT)
        : problem(403, "AUTHORIZATION_EXPIRED"),
    );
    setup();
    typeKey(RECIPIENT.key);
    search();
    await screen.findByText("Tomás Cúmulo");
    fill("20,00");
    next();
    await confirmPix();
    expect(await screen.findByText("Operação não concluída")).toBeTruthy();
    expect(
      screen.getByText(
        "A confirmação expirou. Nada foi enviado. Confirme de novo.",
      ),
    ).toBeTruthy();
    expect(calls("/pix/transfers")).toHaveLength(1);
  });

  describe("biometria do aparelho (WebAuthn simulado)", () => {
    let get: ReturnType<typeof vi.fn>;
    const buf = (...bytes: number[]) => new Uint8Array(bytes).buffer;

    beforeEach(() => {
      security.device.credentials = [
        { credentialId: "AQID", createdAt: "2026-12-23T12:00:00Z" },
      ];
      vi.stubGlobal("PublicKeyCredential", {
        isUserVerifyingPlatformAuthenticatorAvailable: async () => true,
      });
      Object.defineProperty(window, "isSecureContext", {
        value: true,
        configurable: true,
      });
      get = vi.fn();
      Object.defineProperty(navigator, "credentials", {
        value: { get, create: vi.fn() },
        configurable: true,
      });
      const route = securityRoute;
      vi.stubGlobal(
        "fetch",
        withCsrf(async (url: string, init?: RequestInit) => {
          if (url.endsWith("/webauthn/authentication-options")) {
            authorizations.push(JSON.parse(String(init!.body)));
            return json(200, {
              requestId: "req-1",
              expiresAt: "",
              publicKey: {
                challenge: "AAEC",
                allowCredentials: [{ id: "AQID", type: "public-key" }],
                userVerification: "required",
                rpId: "localhost",
              },
            });
          }
          if (url.endsWith("/webauthn/authorizations")) {
            const body = JSON.parse(String(init!.body));
            expect(body.requestId).toBe("req-1");
            expect(body.credential.response.signature).toBe("CQ");
            return json(201, {
              token: "dev-1",
              expiresAt: "",
              method: "WEBAUTHN",
            });
          }
          return route(url, init) ?? fetchMock(url, init);
        }),
      );
    });

    it("cancelar a biometria volta ao PIN sem enviar", async () => {
      get.mockRejectedValue(new DOMException("cancelado", "NotAllowedError"));
      await toConfirm();
      fireEvent.click(
        await screen.findByRole("button", {
          name: "Usar biometria do aparelho",
        }),
      );
      expect(
        await screen.findByText(
          "Biometria cancelada. Nada foi enviado. Confirme com o PIN.",
        ),
      ).toBeTruthy();
      expect(get).toHaveBeenCalledOnce();
      expect(calls("/pix/transfers")).toHaveLength(0);
      // O PIN continua disponível e funciona.
      typePin(PIN);
      fireEvent.click(screen.getByRole("button", { name: "Confirmar Pix" }));
      expect(await screen.findByText("Pix enviado")).toBeTruthy();
      expect(calls("/pix/transfers")).toHaveLength(1);
    });

    it("com a assinatura do aparelho, envia com o token emitido pelo servidor", async () => {
      get.mockResolvedValue({
        id: "AQID",
        rawId: buf(1, 2, 3),
        type: "public-key",
        authenticatorAttachment: "platform",
        getClientExtensionResults: () => ({}),
        response: {
          clientDataJSON: buf(7),
          authenticatorData: buf(8),
          signature: buf(9),
          userHandle: buf(5),
        },
      });
      await toConfirm();
      fireEvent.click(
        await screen.findByRole("button", {
          name: "Usar biometria do aparelho",
        }),
      );
      expect(await screen.findByText("Pix enviado")).toBeTruthy();
      // A operação vai nas opções; o desafio chega ao navegador como ArrayBuffer.
      expect(authorizations[0]).toMatchObject({
        operation: { type: "PIX", amountCents: 2000, keyId: KEY_ID },
      });
      const options = get.mock.calls[0][0].publicKey;
      expect(options.challenge).toBeInstanceOf(ArrayBuffer);
      expect(options.userVerification).toBe("required");
      expect(calls("/pix/transfers")).toHaveLength(1);
      expect(
        calls("/pix/transfers")[0][1].headers["X-Nimbo-Authorization"],
      ).toBe("dev-1");
    });

    it("sem autenticador de plataforma, só oferece o PIN", async () => {
      vi.stubGlobal("PublicKeyCredential", {
        isUserVerifyingPlatformAuthenticatorAvailable: async () => false,
      });
      await toConfirm();
      await screen.findByLabelText("PIN de movimentação");
      await waitFor(() =>
        expect(
          screen.queryByRole("button", { name: "Usar biometria do aparelho" }),
        ).toBeNull(),
      );
      expect(get).not.toHaveBeenCalled();
    });
  });
});
