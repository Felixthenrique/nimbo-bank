// @vitest-environment jsdom
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { forgetCsrf } from "../api";
import { TEST_CSRF, withCsrf } from "../testing/csrf";
import { Welcome } from "./Welcome";

const OLD = "11111111-1111-4111-8111-111111111111";
const NEW = "22222222-2222-4222-8222-222222222222";
const PASSWORD = "NuvemTeste42!";
const USER = {
  accountId: NEW,
  email: "lia.cirro@nimbo.test",
  holderName: "Lia Cirro",
};

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

let fetchMock: ReturnType<typeof vi.fn>;

beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal("fetch", withCsrf(fetchMock));
  localStorage.clear();
});

afterEach(() => {
  cleanup();
  forgetCsrf();
  vi.unstubAllGlobals();
});

// Com erro, o texto do rótulo inclui a mensagem; por isso o rótulo é comparado pelo começo.
const field = (label: string) =>
  screen.getByLabelText(new RegExp(`^${label}`)) as HTMLInputElement;
const type = (label: string, value: string) =>
  fireEvent.change(field(label), { target: { value } });
const toRegister = () =>
  fireEvent.click(screen.getByRole("button", { name: "Criar conta de teste" }));
// "Entrar" aparece no seletor e no botão de envio; o de envio é o último.
const submit = (name: RegExp | string) =>
  fireEvent.click(screen.getAllByRole("button", { name }).at(-1)!);
const body = (call: unknown[]) =>
  JSON.parse((call[1] as RequestInit).body as string);

function fillRegistration(overrides: Partial<Record<string, string>> = {}) {
  type("Nome", overrides.name ?? "  Lia   Cirro ");
  type("E-mail", overrides.email ?? " Lia.Cirro@NIMBO.com ");
  type("Senha de acesso", overrides.password ?? PASSWORD);
  type("Repita a senha", overrides.confirmation ?? PASSWORD);
}

describe("Welcome", () => {
  it("abre acesso temporário sem pedir e-mail ou senha e impede cliques repetidos", async () => {
    let finish!: (reply: Response) => void;
    const fakeGuest = { ...USER, guestExpiresAt: "2026-12-23T13:30:00Z" };
    fetchMock.mockReturnValue(
      new Promise<Response>((resolve) => {
        finish = resolve;
      }),
    );
    const onSignedIn = vi.fn();
    render(<Welcome notice={null} onSignedIn={onSignedIn} />);
    fireEvent.click(
      screen.getByRole("button", { name: "Experimentar sem cadastro" }),
    );
    const busy = await screen.findByRole("button", {
      name: "Preparando sua conta…",
    });
    expect((busy as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(busy);
    finish(json(201, fakeGuest));
    await waitFor(() => expect(onSignedIn).toHaveBeenCalledWith(fakeGuest));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe("/api/auth/guest");
    expect(body(fetchMock.mock.calls[0])).toEqual({});
    expect(localStorage.length).toBe(0);
  });

  it("entra com e-mail normalizado e senha, com CSRF e sem guardar nada no navegador", async () => {
    fetchMock.mockResolvedValue(json(200, USER));
    const onSignedIn = vi.fn();
    render(<Welcome notice={null} onSignedIn={onSignedIn} />);

    type("E-mail", " Lia.Cirro@NIMBO.test ");
    type("Senha de acesso", PASSWORD);
    submit("Entrar");

    await waitFor(() => expect(onSignedIn).toHaveBeenCalledWith(USER));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe("/api/auth/login");
    expect(url).not.toContain(PASSWORD);
    expect(init.headers[TEST_CSRF.headerName]).toBe(TEST_CSRF.token);
    expect(body(fetchMock.mock.calls[0])).toEqual({
      email: "lia.cirro@nimbo.test",
      password: PASSWORD,
    });
    // Nem a senha nem o token CSRF ficam no armazenamento do navegador.
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
    expect(field("Senha de acesso").value).toBe("");
  });

  it("preenche o e-mail interno conforme o nome muda e permite escolher outro endereço", () => {
    render(<Welcome notice={null} onSignedIn={vi.fn()} />);
    toRegister();
    type("Nome", "João Félix");
    expect(field("E-mail").value).toBe("joao@nimbo.com");
    type("Nome", "João Félix Silva");
    expect(field("E-mail").value).toBe("joao@nimbo.com");
    type("E-mail", "joao.felix2@nimbo.com");
    type("Nome", "João Félix");
    expect(field("E-mail").value).toBe("joao.felix2@nimbo.com");
  });

  it("mostra e esconde a senha e a confirmação sem enviar o formulário", () => {
    render(<Welcome notice={null} onSignedIn={vi.fn()} />);
    type("Senha de acesso", PASSWORD);
    expect(field("Senha de acesso").type).toBe("password");
    fireEvent.click(screen.getByRole("button", { name: "Mostrar senha" }));
    expect(field("Senha de acesso").type).toBe("text");
    expect(field("Senha de acesso").value).toBe(PASSWORD);
    fireEvent.click(screen.getByRole("button", { name: "Ocultar senha" }));
    expect(field("Senha de acesso").type).toBe("password");
    toRegister();
    type("Repita a senha", PASSWORD);
    fireEvent.click(
      screen.getByRole("button", { name: "Mostrar confirmação" }),
    );
    expect(field("Repita a senha").type).toBe("text");
    expect(field("Senha de acesso").type).toBe("password");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("senha errada mostra mensagem genérica e libera o botão", async () => {
    fetchMock.mockResolvedValue(
      json(401, {
        status: 401,
        code: "INVALID_CREDENTIALS",
        detail: "Invalid email or password.",
      }),
    );
    const onSignedIn = vi.fn();
    render(<Welcome notice={null} onSignedIn={onSignedIn} />);

    type("E-mail", "quem@nimbo.test");
    type("Senha de acesso", "senha-errada-00");
    submit("Entrar");

    expect((await screen.findByRole("alert")).textContent).toBe(
      "E-mail ou senha incorretos.",
    );
    expect(
      (
        screen
          .getAllByRole("button", { name: "Entrar" })
          .at(-1) as HTMLButtonElement
      ).disabled,
    ).toBe(false);
    expect(onSignedIn).not.toHaveBeenCalled();
  });

  it("cliques repetidos no Entrar enviam um único login", async () => {
    let finish!: (r: Response) => void;
    fetchMock.mockReturnValue(
      new Promise<Response>((resolve) => (finish = resolve)),
    );
    const onSignedIn = vi.fn();
    render(<Welcome notice={null} onSignedIn={onSignedIn} />);

    type("E-mail", "lia.cirro@nimbo.test");
    type("Senha de acesso", PASSWORD);
    submit("Entrar");
    const busy = await screen.findByRole("button", { name: "Conectando…" });
    expect((busy as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(busy);
    fireEvent.submit(busy.closest("form")!);

    finish(json(200, USER));
    await waitFor(() => expect(onSignedIn).toHaveBeenCalledOnce());
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("cria a conta de teste com dados normalizados e avisa que o e-mail é fictício", async () => {
    fetchMock.mockResolvedValue(json(201, USER));
    const onSignedIn = vi.fn();
    render(<Welcome notice={null} onSignedIn={onSignedIn} />);

    toRegister();
    expect(screen.getByText(/Nenhuma mensagem é enviada/)).toBeTruthy();
    expect(screen.getByText("@nimbo.com")).toBeTruthy();
    fillRegistration();
    submit("Criar conta e entrar");

    await waitFor(() => expect(onSignedIn).toHaveBeenCalledWith(USER));
    expect(fetchMock.mock.calls[0][0]).toBe("/api/auth/register");
    expect(body(fetchMock.mock.calls[0])).toEqual({
      email: "lia.cirro@nimbo.com",
      holderName: "Lia Cirro",
      password: PASSWORD,
      passwordConfirmation: PASSWORD,
    });
  });

  it("valida o cadastro antes de enviar: e-mail real, senha só de números e confirmação diferente", () => {
    render(<Welcome notice={null} onSignedIn={vi.fn()} />);
    toRegister();

    fillRegistration({
      email: "lia@gmail.com",
      password: "123456",
      confirmation: "123456",
    });
    submit("Criar conta e entrar");
    expect(screen.getByText(/endereço interno @nimbo.com/)).toBeTruthy();
    expect(screen.getByText(/de 8 a 16 caracteres\./)).toBeTruthy();

    fillRegistration({ password: "1234567890", confirmation: "1234567890" });
    submit("Criar conta e entrar");
    expect(screen.getByText(/não pode ser só números/)).toBeTruthy();

    fillRegistration({ confirmation: "outra-senha-99" });
    submit("Criar conta e entrar");
    expect(screen.getByText("As duas senhas não são iguais.")).toBeTruthy();

    // Mais de 16 caracteres são recusados mesmo para emojis.
    fillRegistration({
      password: "🌧".repeat(25),
      confirmation: "🌧".repeat(25),
    });
    submit("Criar conta e entrar");
    expect(screen.getByText(/de 8 a 16 caracteres/)).toBeTruthy();

    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("e-mail recusado no cadastro não revela se já existe", async () => {
    fetchMock.mockResolvedValue(
      json(409, { status: 409, code: "REGISTRATION_REJECTED" }),
    );
    render(<Welcome notice={null} onSignedIn={vi.fn()} />);
    toRegister();
    fillRegistration();
    submit("Criar conta e entrar");
    expect((await screen.findByRole("alert")).textContent).toMatch(
      /Escolha outro endereço interno/,
    );
  });

  it("trocar entre Entrar e Criar conta apaga a senha digitada", () => {
    render(<Welcome notice={null} onSignedIn={vi.fn()} />);
    type("Senha de acesso", PASSWORD);
    toRegister();
    expect(field("Senha de acesso").value).toBe("");
    type("Senha de acesso", PASSWORD);
    fireEvent.click(screen.getAllByRole("button", { name: "Entrar" })[0]);
    expect(field("Senha de acesso").value).toBe("");
  });

  it("com a API fora do ar, mostra o erro e libera o botão", async () => {
    fetchMock.mockResolvedValue(new Response("", { status: 502 }));
    const onSignedIn = vi.fn();
    render(<Welcome notice={null} onSignedIn={onSignedIn} />);

    type("E-mail", "lia.cirro@nimbo.test");
    type("Senha de acesso", PASSWORD);
    submit("Entrar");
    expect(await screen.findByRole("alert")).toHaveProperty(
      "textContent",
      expect.stringMatching(/API está rodando/),
    );
    expect(
      (
        screen
          .getAllByRole("button", { name: "Entrar" })
          .at(-1) as HTMLButtonElement
      ).disabled,
    ).toBe(false);
    expect(onSignedIn).not.toHaveBeenCalled();
  });

  it("um ID de conta salvo por versões antigas não dá acesso nem é consultado", () => {
    localStorage.setItem("nimbo.account", OLD);
    const onSignedIn = vi.fn();
    render(
      <Welcome
        notice="Conta antiga não entra mais pelo ID."
        onSignedIn={onSignedIn}
      />,
    );

    expect(screen.getByRole("status").textContent).toMatch(
      /não entra mais pelo ID/,
    );
    // Não há mais "Usar conta de teste" nem "Restaurar pelo ID".
    expect(
      screen.queryByRole("button", { name: "Usar conta de teste" }),
    ).toBeNull();
    expect(
      screen.queryByRole("button", { name: "Restaurar pelo ID" }),
    ).toBeNull();
    expect(screen.queryByLabelText("ID da conta")).toBeNull();
    expect(fetchMock).not.toHaveBeenCalled();
    expect(onSignedIn).not.toHaveBeenCalled();
  });

  it("o ID da conta antiga no campo de e-mail é recusado como credencial", async () => {
    fetchMock.mockResolvedValue(
      json(401, { status: 401, code: "INVALID_CREDENTIALS" }),
    );
    const onSignedIn = vi.fn();
    render(<Welcome notice={null} onSignedIn={onSignedIn} />);

    type("E-mail", OLD);
    type("Senha de acesso", PASSWORD);
    submit("Entrar");
    expect((await screen.findByRole("alert")).textContent).toBe(
      "E-mail ou senha incorretos.",
    );
    expect(
      fetchMock.mock.calls.every(([url]) => !String(url).includes(OLD)),
    ).toBe(true);
    expect(onSignedIn).not.toHaveBeenCalled();
  });
});
