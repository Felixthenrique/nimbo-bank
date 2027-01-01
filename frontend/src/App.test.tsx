// @vitest-environment jsdom
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";
import { forgetCsrf } from "./api";
import { withCsrf } from "./testing/csrf";

const ME = "11111111-1111-4111-8111-111111111111";
const OTHER = "33333333-3333-4333-8333-333333333333";
const KEY_ID = "44444444-4444-4444-8444-444444444444";
const RECIPIENT = {
  keyId: KEY_ID,
  holderName: "Tomás Cúmulo",
  keyType: "EMAIL",
  key: "tomas.4821@nimbo.test",
};
const PASSWORD = "nuvem-de-teste-42";

// Usuários do servidor falso: o cookie de sessão é imitado pela variável `signedIn`.
const USERS: Record<
  string,
  { accountId: string; email: string; holderName: string; balanceCents: number }
> = {
  "lia.cirro@nimbo.test": {
    accountId: ME,
    email: "lia.cirro@nimbo.test",
    holderName: "Lia Cirro",
    balanceCents: 5000,
  },
  "tom.garoa@nimbo.test": {
    accountId: OTHER,
    email: "tom.garoa@nimbo.test",
    holderName: "Tom Garoa",
    balanceCents: 1234,
  },
};
let signedIn: (typeof USERS)[string] | null;

let fetchMock: ReturnType<typeof vi.fn>;
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
const unauthenticated = () =>
  json(401, {
    status: 401,
    code: "AUTHENTICATION_REQUIRED",
    detail: "Sign in to continue.",
  });
const publicUser = (u: (typeof USERS)[string]) => ({
  accountId: u.accountId,
  email: u.email,
  holderName: u.holderName,
});

const title = () => screen.getByRole("heading", { level: 1 }).textContent;
const click = (name: string | RegExp) =>
  fireEvent.click(screen.getByRole("button", { name }));
const back = () =>
  fireEvent.click(screen.getAllByRole("button", { name: "Voltar" })[0]);
const mutations = () =>
  fetchMock.mock.calls.filter(
    ([, init]) => init?.method && init.method !== "GET",
  );
const LOGIN = "/api/auth/login";

async function signIn(email = "lia.cirro@nimbo.test") {
  fireEvent.change(await screen.findByLabelText(/^E-mail/), {
    target: { value: email },
  });
  fireEvent.change(screen.getByLabelText(/^Senha de acesso/), {
    target: { value: PASSWORD },
  });
  await act(async () =>
    fireEvent.click(screen.getAllByRole("button", { name: "Entrar" }).at(-1)!),
  );
}

async function enter() {
  render(<App />);
  await signIn();
  await screen.findByText("R$ 50,00");
}

beforeEach(() => {
  localStorage.clear();
  signedIn = null;
  vi.spyOn(window, "scrollTo").mockImplementation(() => undefined);
  fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
    if (url === "/api/auth/me")
      return signedIn ? json(200, publicUser(signedIn)) : unauthenticated();
    if (url === LOGIN && init?.method === "POST") {
      const { email, password } = JSON.parse(init.body as string);
      const user = USERS[email];
      if (!user || password !== PASSWORD)
        return json(401, { status: 401, code: "INVALID_CREDENTIALS" });
      signedIn = user;
      return json(200, publicUser(user));
    }
    if (url === "/api/auth/logout" && init?.method === "POST") {
      signedIn = null;
      return new Response(null, { status: 204 });
    }
    // Rotas da conta: sem sessão é 401; conta de outra pessoa é 403.
    if (!signedIn) return unauthenticated();
    if (
      url.startsWith("/api/accounts/") &&
      !url.startsWith(`/api/accounts/${signedIn.accountId}/`)
    ) {
      return json(403, { status: 403, code: "ACCESS_DENIED" });
    }
    if (url.includes("/statement/page?") || url.endsWith("/statement")) {
      return json(200, {
        accountId: signedIn.accountId,
        holderName: signedIn.holderName,
        balanceCents: signedIn.balanceCents,
        transactions: [],
        nextCursor: null,
      });
    }
    if (url.endsWith("/pix-keys/random") && init?.method === "POST") {
      return json(201, {
        keyId: KEY_ID,
        type: "RANDOM",
        value: "56dbb96e-b8ce-4cf8-a540-88bef44d51de",
        createdAt: "",
      });
    }
    if (url.endsWith("/pix-keys")) return json(200, []);
    if (url.includes("/pix/recipient")) return json(200, RECIPIENT);
    return json(500, {});
  });
  vi.stubGlobal("fetch", withCsrf(fetchMock));
});

afterEach(() => {
  cleanup();
  forgetCsrf();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe("navegação", () => {
  it("abre a sessão temporária e esconde a conta quando o prazo termina", async () => {
    // Emulate a browser timer firing early once; expiry must re-arm itself.
    const originalTimeout = window.setTimeout.bind(window);
    let earlyTimer = false;
    vi.spyOn(window, "setTimeout").mockImplementation(
      (handler, delay, ...args) => {
        if (
          !earlyTimer &&
          typeof delay === "number" &&
          delay > 100 &&
          delay <= 500
        ) {
          earlyTimer = true;
          return originalTimeout(
            handler,
            1,
            ...args,
          ) as unknown as NodeJS.Timeout;
        }
        return originalTimeout(
          handler,
          delay,
          ...args,
        ) as unknown as NodeJS.Timeout;
      },
    );
    const previous = fetchMock.getMockImplementation() as (
      url: string,
      init?: RequestInit,
    ) => Promise<Response>;
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (url === "/api/auth/guest") {
        signedIn = USERS["lia.cirro@nimbo.test"];
        return json(201, {
          ...publicUser(signedIn),
          guestExpiresAt: new Date(Date.now() + 500).toISOString(),
        });
      }
      return previous(url, init);
    });
    render(<App />);
    fireEvent.click(
      await screen.findByRole("button", { name: "Experimentar sem cadastro" }),
    );
    expect(await screen.findByText(/Temporária · até/)).toBeTruthy();
    expect(
      await screen.findByText(
        "Seu acesso temporário terminou. Experimente novamente ou crie uma conta de teste.",
        {},
        { timeout: 2500 },
      ),
    ).toBeTruthy();
    expect(screen.queryByText(/Temporária · até/)).toBeNull();
    expect(earlyTimer).toBe(true);
  });

  it("explica o acesso temporário e encerra a demonstração pelo perfil", async () => {
    const previous = fetchMock.getMockImplementation() as (
      url: string,
      init?: RequestInit,
    ) => Promise<Response>;
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (url === "/api/auth/guest") {
        signedIn = USERS["lia.cirro@nimbo.test"];
        return json(201, {
          ...publicUser(signedIn),
          guestExpiresAt: new Date(Date.now() + 1800000).toISOString(),
        });
      }
      return previous(url, init);
    });
    render(<App />);
    fireEvent.click(
      await screen.findByRole("button", { name: "Experimentar sem cadastro" }),
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Abrir perfil" }),
    );
    expect(screen.getByText("Demonstração temporária · Nimbo")).toBeTruthy();
    expect(
      screen.getByText(/Esta conta não possui e-mail de login nem senha/),
    ).toBeTruthy();
    expect(screen.queryByText("lia.cirro@nimbo.test")).toBeNull();
    expect(screen.queryByRole("button", { name: /Trocar conta/ })).toBeNull();
    click(/Encerrar demonstração/);
    expect(
      await screen.findByText(
        "Demonstração encerrada. Experimente novamente quando quiser.",
      ),
    ).toBeTruthy();
    expect(signedIn).toBeNull();
  });

  it("avatar abre perfil e permite editar apelido sem alterar o nome do titular", async () => {
    await enter();
    click("Abrir perfil");
    expect(title()).toBe("Meu perfil");
    expect(screen.queryByText(ME)).toBeNull();
    expect(screen.queryByRole("button", { name: "Copiar ID" })).toBeNull();
    click(/Editar dados/);
    fireEvent.change(screen.getByLabelText("Apelido (opcional)"), {
      target: { value: "Lia Horizonte" },
    });
    click("Salvar dados");
    expect(screen.getByText("Lia Horizonte")).toBeTruthy();
    expect(screen.getByText("Lia Cirro")).toBeTruthy();
    expect(screen.queryByRole("button", { name: /Fechar conta/ })).toBeNull();
    back();
    expect(screen.getByRole("heading", { name: "Olá, Lia" })).toBeTruthy();
    click("Abrir perfil");
    expect(screen.getByText("Lia Horizonte")).toBeTruthy();
    click(/Sair/);
    expect(
      await screen.findByText("Seu banco leve, para testar sem medo."),
    ).toBeTruthy();
    expect(localStorage.getItem("nimbo.account")).toBeNull();
    // Sair encerra a sessão no servidor, não só na tela.
    await waitFor(() =>
      expect(mutations().map(([url]) => url)).toEqual([
        LOGIN,
        "/api/auth/logout",
      ]),
    );
    expect(signedIn).toBeNull();
    expect(screen.queryByText("R$ 50,00")).toBeNull();
  });

  it("barra inferior navega sem acumular telas e some durante pagamentos", async () => {
    await enter();
    const nav = () =>
      within(screen.getByRole("navigation", { name: "Navegação principal" }));
    expect(
      nav()
        .getByRole("button", { name: "Ir para Início" })
        .getAttribute("aria-current"),
    ).toBe("page");
    fireEvent.click(nav().getByRole("button", { name: "Ir para Pix" }));
    expect(title()).toBe("Pix");
    expect(
      nav()
        .getByRole("button", { name: "Ir para Pix" })
        .getAttribute("aria-current"),
    ).toBe("page");
    expect(nav().getAllByRole("button")).toHaveLength(5);
    fireEvent.click(nav().getByRole("button", { name: "Ir para Crédito" }));
    expect(
      await screen.findByRole("heading", { name: "Crédito" }),
    ).toBeTruthy();
    expect(
      nav()
        .getByRole("button", { name: "Ir para Crédito" })
        .getAttribute("aria-current"),
    ).toBe("page");
    const products = within(
      await screen.findByRole("region", { name: "Produtos de crédito" }),
    );
    expect(
      products.getByRole("button", { name: /Cartão de crédito/ }),
    ).toBeTruthy();
    expect(products.getByRole("button", { name: /Empréstimo/ })).toBeTruthy();
    expect(products.getByRole("button", { name: /Nimbo Score/ })).toBeTruthy();
    fireEvent.click(nav().getByRole("button", { name: "Ir para Extrato" }));
    expect(title()).toBe("Extrato");
    fireEvent.click(nav().getByRole("button", { name: "Ir para Menu" }));
    expect(title()).toBe("Menu");
    expect(screen.queryByRole("button", { name: "Voltar" })).toBeNull();
    expect(screen.getByRole("button", { name: /Segurança/ })).toBeTruthy();
    expect(screen.getByRole("button", { name: /Nimbo Reserva/ })).toBeTruthy();
    expect(screen.getByRole("button", { name: /Nimbo Score/ })).toBeTruthy();
    click(/Minhas chaves/);
    expect(title()).toBe("Minhas chaves Pix");
    expect(
      screen.queryByRole("navigation", { name: "Navegação principal" }),
    ).toBeNull();
    await act(async () => undefined);
    back();
    expect(title()).toBe("Menu");
    fireEvent.click(nav().getByRole("button", { name: "Ir para Pix" }));
    click("Nova transferência");
    expect(
      screen.queryByRole("navigation", { name: "Navegação principal" }),
    ).toBeNull();
    back();
    fireEvent.click(nav().getByRole("button", { name: "Ir para Início" }));
    expect(title()).toBe("Olá, Lia");
    expect(mutations().map(([url]) => url)).toEqual([LOGIN]);
  });

  it("Pix abre a área Pix e cada atalho volta para ela", async () => {
    await enter();
    click("Pix");
    expect(title()).toBe("Pix");
    const shortcuts = () =>
      within(screen.getByRole("navigation", { name: "Atalhos Pix" }));

    for (const [label, screenTitle] of [
      ["Ler QR Code", "Ler QR Code"],
      ["Pix Copia e Cola", "Pix Copia e Cola"],
      ["Minhas chaves", "Minhas chaves Pix"],
      ["Gerar QR Code", "Gerar QR Code"],
    ]) {
      fireEvent.click(shortcuts().getByRole("button", { name: label }));
      expect(title()).toBe(screenTitle);
      await act(async () => undefined);
      back();
      expect(title()).toBe("Pix");
    }

    click("Nova transferência");
    expect(screen.getByLabelText("Chave Pix do destinatário")).toBeTruthy();
    back();
    expect(title()).toBe("Pix");
    click("Ir para Início");
    expect(screen.getByRole("heading", { name: "Olá, Lia" })).toBeTruthy();
    expect(mutations().map(([url]) => url)).toEqual([LOGIN]);
  });

  it("Gerar QR Code sem chave cria uma aleatória só ao gerar e não movimenta saldo", async () => {
    await enter();
    click("Pix");
    fireEvent.click(
      within(screen.getByRole("navigation", { name: "Atalhos Pix" })).getByRole(
        "button",
        { name: "Gerar QR Code" },
      ),
    );
    expect(title()).toBe("Gerar QR Code");
    expect(mutations().map(([url]) => url)).toEqual([LOGIN]);

    fireEvent.change(await screen.findByLabelText("Valor"), {
      target: { value: "7,50" },
    });
    await act(async () => click("Gerar QR Code"));
    expect(
      await screen.findByLabelText("Código Pix Copia e Cola"),
    ).toBeTruthy();
    expect(mutations().map(([url]) => url)).toEqual([
      LOGIN,
      `/api/accounts/${ME}/pix-keys/random`,
    ]);
    back();
    expect(title()).toBe("Pix");
  });

  it("Transferir na Home abre a busca por chave e volta para a Home", async () => {
    await enter();
    click("Transferir");
    expect(screen.getByLabelText("Chave Pix do destinatário")).toBeTruthy();
    back();
    expect(screen.getByRole("heading", { name: "Olá, Lia" })).toBeTruthy();
  });

  it("Copia e Cola leva ao pagamento por código e o voltar retorna ao Copia e Cola", async () => {
    await enter();
    click("Pix");
    fireEvent.click(
      within(screen.getByRole("navigation", { name: "Atalhos Pix" })).getByRole(
        "button",
        { name: "Pix Copia e Cola" },
      ),
    );
    fireEvent.change(screen.getByLabelText("Código Pix"), {
      target: { value: `NIMBO-PIX|1|EMAIL|${RECIPIENT.key}|${KEY_ID}|1050` },
    });
    click("Continuar");
    expect(await screen.findByText("Tomás Cúmulo")).toBeTruthy();
    expect(title()).toBe("Pagar com código");
    expect(
      (screen.getByPlaceholderText("0,00") as HTMLInputElement).value,
    ).toBe("10,50");
    // Nada foi enviado: só consultas (além do login).
    expect(mutations().map(([url]) => url)).toEqual([LOGIN]);

    back();
    expect(title()).toBe("Pix Copia e Cola");
    back();
    expect(title()).toBe("Pix");
  });

  it("sugestão da área Pix abre a transferência já consultada", async () => {
    localStorage.setItem(
      `nimbo.pixContacts.${ME}`,
      JSON.stringify([
        { name: "Tomás Cúmulo", keyType: "EMAIL", key: RECIPIENT.key },
      ]),
    );
    await enter();
    click("Pix");
    click(/Tomás Cúmulo/);
    expect(await screen.findByPlaceholderText("0,00")).toBeTruthy();
    back();
    // Do valor volta para a busca; dela, para a área Pix.
    expect(screen.getByLabelText("Chave Pix do destinatário")).toBeTruthy();
    back();
    expect(title()).toBe("Pix");
  });
});

describe("sessão", () => {
  it("ao recarregar, restaura a sessão do cookie via /auth/me sem pedir senha", async () => {
    signedIn = USERS["lia.cirro@nimbo.test"];
    render(<App />);
    expect(screen.getByText("Conferindo sua sessão…")).toBeTruthy();
    expect(await screen.findByText("R$ 50,00")).toBeTruthy();
    expect(fetchMock.mock.calls[0][0]).toBe("/api/auth/me");
    expect(mutations()).toEqual([]);
  });

  it("ID salvo pela versão antiga é apagado e não dá acesso", async () => {
    localStorage.setItem("nimbo.account", ME);
    localStorage.setItem(
      "nimbo.pixContacts",
      JSON.stringify([
        { name: "Tomás Cúmulo", keyType: "EMAIL", key: RECIPIENT.key },
      ]),
    );
    render(<App />);

    expect(
      await screen.findByText(
        /não dá para entrar nelas\s+nem recuperá-las pelo ID/,
      ),
    ).toBeTruthy();
    expect(
      screen.getByText("Seu banco leve, para testar sem medo."),
    ).toBeTruthy();
    expect(localStorage.getItem("nimbo.account")).toBeNull();
    expect(localStorage.getItem("nimbo.pixContacts")).toBeNull();
    // Nenhuma rota da conta foi chamada com o ID antigo.
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual(["/api/auth/me"]);
  });

  it("sessão expirada no servidor volta ao login sem deixar dados da conta à vista", async () => {
    await enter();
    // O servidor esqueceu a sessão (expirou ou reiniciou).
    signedIn = null;
    await act(async () => click("Atualizar saldo"));

    expect(await screen.findByText(/Sua sessão terminou/)).toBeTruthy();
    expect(
      screen.getByText("Seu banco leve, para testar sem medo."),
    ).toBeTruthy();
    expect(screen.queryByText("R$ 50,00")).toBeNull();
    expect(screen.queryByText(/Olá, Lia/)).toBeNull();

    // Entrar de novo funciona e busca um token CSRF novo.
    await signIn();
    expect(await screen.findByText("R$ 50,00")).toBeTruthy();
  });

  it("trocar conta encerra a sessão e a próxima conta não vê saldo nem contatos da anterior", async () => {
    localStorage.setItem(
      `nimbo.pixContacts.${ME}`,
      JSON.stringify([
        { name: "Tomás Cúmulo", keyType: "EMAIL", key: RECIPIENT.key },
      ]),
    );
    await enter();
    click("Abrir perfil");
    click(/Trocar conta/);
    expect(
      await screen.findByText(/Entre com outra conta de teste/),
    ).toBeTruthy();
    await waitFor(() => expect(signedIn).toBeNull());

    await signIn("tom.garoa@nimbo.test");
    expect(await screen.findByText("R$ 12,34")).toBeTruthy();
    expect(screen.queryByText("R$ 50,00")).toBeNull();
    click("Pix");
    expect(screen.queryByRole("button", { name: /Tomás Cúmulo/ })).toBeNull();
    // Nenhuma chamada da nova sessão tocou a conta anterior.
    const afterSwitch = fetchMock.mock.calls.map(([url]) => String(url));
    const lastLogin = afterSwitch.lastIndexOf(LOGIN);
    expect(afterSwitch.slice(lastLogin).some((url) => url.includes(ME))).toBe(
      false,
    );
  });

  it("não libera outro login até o servidor confirmar a saída", async () => {
    const original = fetchMock.getMockImplementation() as (
      url: string,
      init?: RequestInit,
    ) => Promise<Response>;
    let finish!: () => void;
    const pending = new Promise<void>((resolve) => {
      finish = resolve;
    });
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (url === "/api/auth/logout") await pending;
      return original(url, init);
    });
    await enter();
    click("Abrir perfil");
    click(/Trocar conta/);
    expect(screen.getByText("Encerrando sua sessão…")).toBeTruthy();
    expect(screen.queryByLabelText(/^E-mail/)).toBeNull();
    expect(screen.queryByText("R$ 50,00")).toBeNull();
    await act(async () => finish());
    expect(
      await screen.findByText(/Entre com outra conta de teste/),
    ).toBeTruthy();
    expect(signedIn).toBeNull();
  });

  it("saída sem resposta oferece nova tentativa sem expor os dados ou outro login", async () => {
    const original = fetchMock.getMockImplementation() as (
      url: string,
      init?: RequestInit,
    ) => Promise<Response>;
    let unavailable = true;
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (url === "/api/auth/logout" && unavailable) throw new Error("network");
      return original(url, init);
    });
    await enter();
    click("Abrir perfil");
    click(/Sair/);
    expect((await screen.findByRole("alert")).textContent).toContain(
      "Não foi possível encerrar sua sessão no servidor.",
    );
    expect(screen.queryByLabelText(/^E-mail/)).toBeNull();
    expect(screen.queryByText("R$ 50,00")).toBeNull();
    unavailable = false;
    await act(async () => click("Tentar novamente"));
    expect(await screen.findByLabelText(/^E-mail/)).toBeTruthy();
    expect(signedIn).toBeNull();
  });

  it("senha errada no app não abre a conta", async () => {
    render(<App />);
    fireEvent.change(await screen.findByLabelText(/^E-mail/), {
      target: { value: "lia.cirro@nimbo.test" },
    });
    fireEvent.change(screen.getByLabelText(/^Senha de acesso/), {
      target: { value: "senha-errada-00" },
    });
    await act(async () =>
      fireEvent.click(
        screen.getAllByRole("button", { name: "Entrar" }).at(-1)!,
      ),
    );
    expect((await screen.findByRole("alert")).textContent).toBe(
      "E-mail ou senha incorretos.",
    );
    expect(
      fetchMock.mock.calls.some(([url]) => String(url).includes("/statement")),
    ).toBe(false);
  });

  it("com a API fora do ar na abertura, mostra o erro e permite tentar de novo", async () => {
    let down = true;
    const original = fetchMock.getMockImplementation() as (
      url: string,
      init?: RequestInit,
    ) => Promise<Response>;
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) =>
      down ? new Response("", { status: 502 }) : original(url, init),
    );
    render(<App />);
    expect((await screen.findByRole("alert")).textContent).toMatch(
      /API está rodando/,
    );
    down = false;
    await act(async () => click("Tentar de novo"));
    expect(
      await screen.findByText("Seu banco leve, para testar sem medo."),
    ).toBeTruthy();
  });
});
