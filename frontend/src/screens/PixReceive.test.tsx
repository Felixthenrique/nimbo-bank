// @vitest-environment jsdom
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PixReceive } from "./PixReceive";
import { parsePixCode } from "../pixCode";
import { withCsrf } from "../testing/csrf";

const ME = "11111111-1111-4111-8111-111111111111";
const EMAIL = {
  keyId: "66666666-6666-4666-8666-666666666666",
  type: "EMAIL",
  value: "lia@nimbo.test",
  createdAt: "",
};
const RANDOM = {
  keyId: "77777777-7777-4777-8777-777777777777",
  type: "RANDOM",
  value: "56dbb96e-b8ce-4cf8-a540-88bef44d51de",
  createdAt: "",
};

let fetchMock: ReturnType<typeof vi.fn>;
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
const calls = (method: string, fragment: string) =>
  fetchMock.mock.calls.filter(
    ([url, init]) =>
      (init?.method ?? "GET") === method && String(url).includes(fragment),
  );

/** Simula a API: lista as chaves atuais; o POST de chave aleatória acrescenta uma. */
function api(initial: unknown[]) {
  const keys = [...initial];
  fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
    if (init?.method === "POST" && url.endsWith("/pix-keys/random")) {
      keys.push(RANDOM);
      return json(201, RANDOM);
    }
    if (url.endsWith("/pix-keys")) return json(200, keys);
    return json(500, {});
  });
}

function setup(
  makeImage = vi.fn(async (_text: string) => "data:image/png;base64,AAAA"),
) {
  render(<PixReceive accountId={ME} onBack={vi.fn()} makeImage={makeImage} />);
  return { makeImage };
}

const amount = () => screen.getByLabelText("Valor") as HTMLInputElement;
const freeToggle = () =>
  screen.getByRole("checkbox", {
    name: "Quem paga escolhe o valor",
  }) as HTMLInputElement;
const generate = async () => {
  await act(async () => {
    fireEvent.click(
      screen.getByRole("button", { name: /Gerar QR Code|Gerando/ }),
    );
  });
};
const generatedCode = (makeImage: ReturnType<typeof vi.fn>) =>
  parsePixCode(makeImage.mock.calls.at(-1)![0] as string);

beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal("fetch", withCsrf(fetchMock));
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("Gerar QR Code", () => {
  it("não mostra escolha de chave nem titular e não chama a API ao abrir", () => {
    api([EMAIL, RANDOM]);
    setup();
    expect(screen.queryByRole("radio")).toBeNull();
    expect(
      screen.queryByText(/lia@nimbo\.test|Recebedor|Gerenciar/),
    ).toBeNull();
    expect(amount().placeholder).toBe("0,00");
    expect(freeToggle().checked).toBe(false);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("valor é obrigatório e positivo por padrão", async () => {
    api([EMAIL]);
    const { makeImage } = setup();
    await generate();
    expect(screen.getByRole("alert").textContent).toBe(
      "Digite um valor válido, como 25,90.",
    );
    fireEvent.change(amount(), { target: { value: "0" } });
    await generate();
    expect(screen.getByRole("alert").textContent).toMatch(/maior que zero/);
    fireEvent.paste(amount(), { clipboardData: { getData: () => "12,345" } });
    await generate();
    expect(screen.getByRole("alert").textContent).toMatch(/valor válido/);
    expect(makeImage).not.toHaveBeenCalled();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("usa a chave aleatória existente, com valor em centavos, e permite copiar e baixar", async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, "clipboard", {
      value: { writeText },
      configurable: true,
    });
    api([EMAIL, RANDOM]);
    const { makeImage } = setup();

    fireEvent.change(amount(), { target: { value: "12,34" } });
    await generate();

    expect(generatedCode(makeImage)).toEqual({
      ok: true,
      code: {
        keyType: "RANDOM",
        key: RANDOM.value,
        keyId: RANDOM.keyId,
        amountCents: 1234,
      },
    });
    expect(amount().value).toBe("12,34");
    expect(screen.getByText("R$ 12,34")).toBeTruthy();
    // A chave só aparece depois de gerado o código.
    expect(screen.getByText(RANDOM.value)).toBeTruthy();
    expect(
      screen.getByAltText("QR Code Pix do Nimbo").getAttribute("src"),
    ).toBe("data:image/png;base64,AAAA");
    const download = screen.getByRole("link", { name: /Baixar imagem/ });
    expect(download.getAttribute("download")).toBe("nimbo-pix-qr.png");

    const text = makeImage.mock.calls[0][0] as string;
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Copiar código" }));
    });
    expect(writeText).toHaveBeenCalledWith(text);
    expect(calls("POST", "")).toHaveLength(0);
  });

  it("sem chave aleatória, usa a primeira chave cadastrada", async () => {
    api([EMAIL]);
    const { makeImage } = setup();
    fireEvent.change(amount(), { target: { value: "5,00" } });
    await generate();
    expect(generatedCode(makeImage)).toMatchObject({
      code: { keyType: "EMAIL", keyId: EMAIL.keyId, amountCents: 500 },
    });
    expect(calls("POST", "")).toHaveLength(0);
  });

  it("sem nenhuma chave, cria uma aleatória só ao gerar, uma única vez", async () => {
    api([]);
    const { makeImage } = setup();
    fireEvent.change(amount(), { target: { value: "10,00" } });
    expect(calls("POST", "")).toHaveLength(0);

    // Dois cliques seguidos: o segundo é ignorado enquanto o primeiro está em andamento.
    await act(async () => {
      const button = screen.getByRole("button", { name: "Gerar QR Code" });
      fireEvent.click(button);
      fireEvent.click(button);
    });
    expect(calls("POST", "/pix-keys/random")).toHaveLength(1);
    expect(generatedCode(makeImage)).toMatchObject({
      code: { keyType: "RANDOM", keyId: RANDOM.keyId },
    });

    // Gerar de novo reaproveita a chave criada.
    fireEvent.click(screen.getByRole("button", { name: "Editar valor" }));
    fireEvent.change(amount(), { target: { value: "20,00" } });
    await generate();
    expect(calls("POST", "/pix-keys/random")).toHaveLength(1);
    expect(generatedCode(makeImage)).toMatchObject({
      code: { amountCents: 2000 },
    });
  });

  it('"Quem paga escolhe o valor" desativa o campo e gera código sem valor', async () => {
    api([RANDOM]);
    const { makeImage } = setup();
    fireEvent.change(amount(), { target: { value: "abc" } });
    fireEvent.click(freeToggle());
    expect(amount().disabled).toBe(true);
    expect(amount().value).toBe("");
    await generate();
    expect(generatedCode(makeImage)).toMatchObject({
      code: { amountCents: null },
    });
    expect(screen.getByText("Valor livre")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Editar valor" }));

    fireEvent.click(freeToggle());
    expect(amount().disabled).toBe(false);
    expect(screen.queryByAltText("QR Code Pix do Nimbo")).toBeNull();
  });

  it("descarta o QR de um valor antigo se o usuário editar durante a geração", async () => {
    api([RANDOM]);
    let finish!: (url: string) => void;
    const makeImage = vi.fn(
      () => new Promise<string>((resolve) => (finish = resolve)),
    );
    setup(makeImage);
    fireEvent.change(amount(), { target: { value: "10,00" } });
    await generate();
    expect(screen.getByRole("button", { name: "Gerando…" })).toBeTruthy();

    fireEvent.change(amount(), { target: { value: "30,00" } });
    await act(async () => finish("data:image/png;base64,OLD"));
    expect(screen.queryByAltText("QR Code Pix do Nimbo")).toBeNull();
    expect(screen.queryByText("R$ 10,00")).toBeNull();
    expect(screen.getByRole("button", { name: "Gerar QR Code" })).toBeTruthy();
  });

  it("mostra erro claro quando a API falha", async () => {
    fetchMock.mockRejectedValue(new TypeError("offline"));
    setup();
    fireEvent.change(amount(), { target: { value: "10,00" } });
    await generate();
    expect(screen.getByRole("alert").textContent).toMatch(
      /^Não foi possível gerar o QR Code\. Sem resposta do servidor/,
    );
    expect(screen.queryByAltText("QR Code Pix do Nimbo")).toBeNull();
  });

  it("sem imagem, o código em texto continua disponível", async () => {
    api([EMAIL]);
    setup(vi.fn(() => Promise.reject(new Error("sem canvas"))));
    fireEvent.click(freeToggle());
    await generate();
    expect(screen.getByText(/Não foi possível desenhar a imagem/)).toBeTruthy();
    expect(
      screen.getByText(/^NIMBO-PIX\|1\|EMAIL\|lia@nimbo\.test\|/),
    ).toBeTruthy();
    expect(screen.queryByRole("link", { name: /Baixar imagem/ })).toBeNull();
  });
});
