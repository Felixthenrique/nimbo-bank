// @vitest-environment jsdom
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PixKeys } from "./PixKeys";
import { withCsrf } from "../testing/csrf";

const ME = "11111111-1111-4111-8111-111111111111";

let fetchMock: ReturnType<typeof vi.fn>;
let stored: { keyId: string; type: string; value: string; createdAt: string }[];

function json(status: number, body: unknown) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

// Simula a API com uma lista em memória, para a tela recarregar dados coerentes.
function fakeApi(
  overrides: (url: string, init?: RequestInit) => Response | undefined = () =>
    undefined,
) {
  fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
    const custom = overrides(url, init);
    if (custom) return custom;
    if (init?.method === "DELETE") {
      stored = stored.filter((k) => !url.endsWith(k.keyId));
      return new Response(null, { status: 204 });
    }
    if (url.endsWith("/pix-keys/random")) {
      const key = {
        keyId: `k${stored.length + 1}`,
        type: "RANDOM",
        value: "56dbb96e-b8ce-4cf8-a540-88bef44d51de",
        createdAt: "",
      };
      stored.push(key);
      return json(201, key);
    }
    if (init?.method === "POST") {
      const body = JSON.parse(String(init.body));
      const value =
        body.type === "PHONE"
          ? `+55${body.key.replace(/\D/g, "").slice(-11)}`
          : body.key;
      const key = {
        keyId: `k${stored.length + 1}`,
        type: body.type,
        value,
        createdAt: "",
      };
      stored.push(key);
      return json(201, key);
    }
    return json(200, stored);
  });
}

const typeKey = (value: string) =>
  fireEvent.change(screen.getByLabelText("Nova chave"), { target: { value } });
const submit = () =>
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar chave" }));
const posts = () =>
  fetchMock.mock.calls.filter(([, init]) => init?.method === "POST");

beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal("fetch", withCsrf(fetchMock));
  stored = [];
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("Minhas chaves Pix", () => {
  it("acesso temporário gera chave aleatória sem reservar identificadores arbitrários", async () => {
    fakeApi();
    render(<PixKeys accountId={ME} temporaryAccess onBack={vi.fn()} />);
    expect(screen.queryByLabelText("Nova chave")).toBeNull();
    fireEvent.click(
      screen.getByRole("button", { name: "Gerar chave aleatória" }),
    );
    expect(
      await screen.findByText("Chave aleatória gerada pelo servidor."),
    ).toBeTruthy();
    expect(posts()[0][0]).toMatch(/pix-keys\/random$/);
  });

  it("avisa para usar só dados fictícios e mostra o estado vazio", async () => {
    fakeApi();
    render(<PixKeys accountId={ME} onBack={vi.fn()} />);
    expect(screen.getByText(/use apenas dados fictícios/i)).toBeTruthy();
    expect(await screen.findByText(/Nenhuma chave cadastrada/)).toBeTruthy();
  });

  it("lista as chaves com tipo e valor formatado", async () => {
    stored = [
      { keyId: "a", type: "CPF", value: "12345678909", createdAt: "" },
      { keyId: "b", type: "PHONE", value: "+5511987654321", createdAt: "" },
    ];
    fakeApi();
    render(<PixKeys accountId={ME} onBack={vi.fn()} />);
    expect(await screen.findByText("123.456.789-09")).toBeTruthy();
    expect(screen.getByText("+55 (11) 98765-4321")).toBeTruthy();
    expect(screen.getByText("Celular")).toBeTruthy();
    expect(screen.getByText("2 de 5")).toBeTruthy();
  });

  it("identifica o tipo e envia a chave normalizada", async () => {
    fakeApi();
    render(<PixKeys accountId={ME} onBack={vi.fn()} />);
    await screen.findByText(/Nenhuma chave cadastrada/);

    typeKey("  Lia.Cirro@NIMBO.test ");
    expect(screen.getByText("Tipo identificado: E-mail")).toBeTruthy();
    submit();
    expect(await screen.findByText("lia.cirro@nimbo.test")).toBeTruthy();
    expect(JSON.parse(posts()[0][1].body)).toEqual({
      key: "lia.cirro@nimbo.test",
      type: "EMAIL",
    });
    expect(
      (screen.getByLabelText("Nova chave") as HTMLInputElement).value,
    ).toBe("");
  });

  it("pede confirmação do tipo para 11 dígitos ambíguos", async () => {
    fakeApi();
    render(<PixKeys accountId={ME} onBack={vi.fn()} />);
    await screen.findByText(/Nenhuma chave cadastrada/);

    typeKey("11900000083");
    submit();
    expect(screen.getByText(/podem ser um CPF ou um celular/)).toBeTruthy();
    expect(posts()).toHaveLength(0);

    fireEvent.click(screen.getByRole("radio", { name: "CPF" }));
    submit();
    await waitFor(() => expect(posts()).toHaveLength(1));
    expect(JSON.parse(posts()[0][1].body)).toEqual({
      key: "11900000083",
      type: "CPF",
    });
  });

  it("recusa dados fora do formato sem chamar a API", async () => {
    fakeApi();
    render(<PixKeys accountId={ME} onBack={vi.fn()} />);
    await screen.findByText(/Nenhuma chave cadastrada/);

    typeKey("lia@gmail.com");
    submit();
    expect(screen.getByText(/E-mails reais não são aceitos/)).toBeTruthy();
    typeKey("123.456.789-00");
    submit();
    expect(screen.getByText(/verificadores não conferem/)).toBeTruthy();
    typeKey("56dbb96e-b8ce-4cf8-a540-88bef44d51de");
    submit();
    expect(screen.getByText(/criadas pelo servidor/)).toBeTruthy();
    expect(posts()).toHaveLength(0);
  });

  it("gera chave aleatória no servidor", async () => {
    fakeApi();
    render(<PixKeys accountId={ME} onBack={vi.fn()} />);
    await screen.findByText(/Nenhuma chave cadastrada/);

    fireEvent.click(
      screen.getByRole("button", { name: /Gerar chave aleatória/ }),
    );
    expect(
      await screen.findByText("56dbb96e-b8ce-4cf8-a540-88bef44d51de"),
    ).toBeTruthy();
    expect(posts()[0][0]).toBe(`/api/accounts/${ME}/pix-keys/random`);
    expect(posts()[0][1].body).toBeUndefined();
  });

  it("explica chave já cadastrada em outra conta", async () => {
    fakeApi((url, init) =>
      init?.method === "POST" && url.endsWith("/pix-keys")
        ? json(409, { status: 409, code: "PIX_KEY_ALREADY_REGISTERED" })
        : undefined,
    );
    render(<PixKeys accountId={ME} onBack={vi.fn()} />);
    await screen.findByText(/Nenhuma chave cadastrada/);
    typeKey("lia@nimbo.test");
    submit();
    expect(
      await screen.findByText(/já está cadastrada, nesta ou em outra conta/),
    ).toBeTruthy();
  });

  it("remove só depois de confirmar", async () => {
    stored = [
      { keyId: "a", type: "EMAIL", value: "lia@nimbo.test", createdAt: "" },
    ];
    fakeApi();
    render(<PixKeys accountId={ME} onBack={vi.fn()} />);
    await screen.findByText("lia@nimbo.test");

    fireEvent.click(
      screen.getByRole("button", { name: "Remover chave lia@nimbo.test" }),
    );
    fireEvent.click(screen.getByRole("button", { name: "Cancelar" }));
    expect(
      fetchMock.mock.calls.some(([, init]) => init?.method === "DELETE"),
    ).toBe(false);

    fireEvent.click(
      screen.getByRole("button", { name: "Remover chave lia@nimbo.test" }),
    );
    fireEvent.click(screen.getByRole("button", { name: "Remover" }));
    expect(await screen.findByText(/Nenhuma chave cadastrada/)).toBeTruthy();
    expect(
      fetchMock.mock.calls.find(([, init]) => init?.method === "DELETE")![0],
    ).toBe(`/api/accounts/${ME}/pix-keys/a`);
  });

  it("bloqueia novos cadastros no limite de 5 chaves", async () => {
    stored = Array.from({ length: 5 }, (_, i) => ({
      keyId: `k${i}`,
      type: "EMAIL",
      value: `c${i}@nimbo.test`,
      createdAt: "",
    }));
    fakeApi();
    render(<PixKeys accountId={ME} onBack={vi.fn()} />);
    await screen.findByText("5 de 5");
    expect(
      screen.getByRole("button", { name: "Cadastrar chave" }),
    ).toHaveProperty("disabled", true);
    expect(
      screen.getByRole("button", { name: /Gerar chave aleatória/ }),
    ).toHaveProperty("disabled", true);
  });
});
