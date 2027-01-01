// @vitest-environment jsdom
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Security } from "./Security";
import { withCsrf } from "../testing/csrf";

const ME = "11111111-1111-4111-8111-111111111111";
const PIN = "246810";

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

let state: {
  pinConfigured: boolean;
  pinLocked: boolean;
  retryAfterSeconds: null;
  remainingAttempts: number;
  device: {
    enabled: boolean;
    rpId: string;
    credentials: { credentialId: string; createdAt: string }[];
  };
};
let fetchMock: ReturnType<typeof vi.fn>;
let create: ReturnType<typeof vi.fn>;
const buf = (...bytes: number[]) => new Uint8Array(bytes).buffer;
const bodies = (fragment: string) =>
  fetchMock.mock.calls
    .filter(([url]) => String(url).endsWith(fragment))
    .map(([, init]) => JSON.parse(init.body));

beforeEach(() => {
  state = {
    pinConfigured: false,
    pinLocked: false,
    retryAfterSeconds: null,
    remainingAttempts: 5,
    device: { enabled: true, rpId: "localhost", credentials: [] },
  };
  fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
    const body = init?.body ? JSON.parse(String(init.body)) : {};
    if (url.endsWith("/security")) return json(200, state);
    if (url.endsWith("/security/pin") && init?.method === "POST") {
      state = { ...state, pinConfigured: true };
      return json(201, state);
    }
    if (url.endsWith("/security/pin") && init?.method === "PUT") {
      return body.currentPin === PIN
        ? json(200, state)
        : json(403, {
            status: 403,
            code: "PIN_INCORRECT",
            remainingAttempts: 4,
          });
    }
    if (url.endsWith("/webauthn/registration-options")) {
      return json(200, {
        requestId: "reg-1",
        expiresAt: "",
        publicKey: {
          challenge: "AAEC",
          rp: { id: "localhost", name: "Nimbo" },
          user: { id: "BQYH", name: ME, displayName: "Conta de teste Nimbo" },
          pubKeyCredParams: [{ type: "public-key", alg: -7 }],
          authenticatorSelection: {
            authenticatorAttachment: "platform",
            userVerification: "required",
          },
          excludeCredentials: [],
        },
      });
    }
    if (url.endsWith("/webauthn/registrations")) {
      state.device.credentials = [
        { credentialId: "AQID", createdAt: "2026-12-23T12:00:00Z" },
      ];
      return json(201, state.device.credentials[0]);
    }
    return json(404, { code: "X" });
  });
  vi.stubGlobal("fetch", withCsrf(fetchMock));
  vi.stubGlobal("PublicKeyCredential", {
    isUserVerifyingPlatformAuthenticatorAvailable: async () => true,
  });
  Object.defineProperty(window, "isSecureContext", {
    value: true,
    configurable: true,
  });
  create = vi.fn();
  Object.defineProperty(navigator, "credentials", {
    value: { create, get: vi.fn() },
    configurable: true,
  });
  localStorage.clear();
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("Segurança", () => {
  it("cadastra o PIN fictício e não o guarda no navegador", async () => {
    render(<Security accountId={ME} onBack={vi.fn()} />);
    expect(
      await screen.findByText(/Não use a senha do seu banco/),
    ).toBeTruthy();
    expect(
      screen.getByText(
        "Cadastre o PIN primeiro. Ele é pedido para ativar a biometria.",
      ),
    ).toBeTruthy();
    for (const weak of [
      "121212",
      "909090",
      "123123",
      "456456",
      "112233",
      "998877",
      "119922",
    ]) {
      fireEvent.change(screen.getByLabelText("Novo PIN de movimentação"), {
        target: { value: weak },
      });
      fireEvent.change(screen.getByLabelText("Repita o PIN"), {
        target: { value: weak },
      });
      fireEvent.click(screen.getByRole("button", { name: "Cadastrar PIN" }));
      expect(screen.getByText(/Evite dígitos repetidos/)).toBeTruthy();
      expect(bodies("/security/pin")).toHaveLength(0);
    }
    fireEvent.change(screen.getByLabelText("Novo PIN de movimentação"), {
      target: { value: PIN },
    });
    fireEvent.change(screen.getByLabelText("Repita o PIN"), {
      target: { value: "246811" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Cadastrar PIN" }));
    expect(
      screen.getByText("Os dois PINs digitados não são iguais."),
    ).toBeTruthy();

    fireEvent.change(screen.getByLabelText("Repita o PIN"), {
      target: { value: PIN },
    });
    fireEvent.click(screen.getByRole("button", { name: "Cadastrar PIN" }));
    expect(await screen.findByText("PIN criado com sucesso.")).toBeTruthy();
    expect(bodies("/security/pin")).toEqual([
      { pin: PIN, pinConfirmation: PIN },
    ]);
    expect(JSON.stringify({ ...localStorage })).not.toContain(PIN);
  });

  it("troca o PIN só com o atual", async () => {
    state.pinConfigured = true;
    render(<Security accountId={ME} onBack={vi.fn()} />);
    fireEvent.click(await screen.findByRole("button", { name: "Alterar PIN" }));
    fireEvent.change(screen.getByLabelText("PIN atual"), {
      target: { value: PIN },
    });
    for (const weak of ["121212", "123123", "112233"]) {
      fireEvent.change(screen.getByLabelText("Novo PIN"), {
        target: { value: weak },
      });
      fireEvent.change(screen.getByLabelText("Repita o novo PIN"), {
        target: { value: weak },
      });
      fireEvent.click(screen.getByRole("button", { name: "Salvar novo PIN" }));
      expect(screen.getByText(/Evite dígitos repetidos/)).toBeTruthy();
      expect(bodies("/security/pin")).toHaveLength(0);
    }
    fireEvent.change(screen.getByLabelText("PIN atual"), {
      target: { value: "975310" },
    });
    fireEvent.change(screen.getByLabelText("Novo PIN"), {
      target: { value: "135792" },
    });
    fireEvent.change(screen.getByLabelText("Repita o novo PIN"), {
      target: { value: "135792" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Salvar novo PIN" }));
    expect(
      await screen.findByText("PIN incorreto. Restam 4 tentativas."),
    ).toBeTruthy();
  });

  it("cadastra o aparelho só depois do toque e do PIN", async () => {
    state.pinConfigured = true;
    create.mockResolvedValue({
      id: "AQID",
      rawId: buf(1, 2, 3),
      type: "public-key",
      authenticatorAttachment: "platform",
      getClientExtensionResults: () => ({}),
      response: {
        clientDataJSON: buf(7),
        attestationObject: buf(8),
        getTransports: () => ["internal"],
      },
    });
    render(<Security accountId={ME} onBack={vi.fn()} />);
    const start = await screen.findByRole("button", {
      name: "Usar biometria do aparelho",
    });
    // Nada de passkey automática ao abrir a tela.
    expect(create).not.toHaveBeenCalled();
    fireEvent.click(start);
    fireEvent.change(
      screen.getByLabelText("Confirme o PIN para cadastrar este aparelho"),
      { target: { value: PIN } },
    );
    expect(
      screen.getByText(
        /O sistema pode pedir Face ID, digital ou o PIN\/senha do próprio aparelho/,
      ),
    ).toBeTruthy();
    fireEvent.click(
      screen.getByRole("button", { name: "Cadastrar este aparelho" }),
    );
    expect(
      await screen.findByText(/Aparelho cadastrado\. No Pix/),
    ).toBeTruthy();

    expect(create).toHaveBeenCalledOnce();
    const options = create.mock.calls[0][0].publicKey;
    expect(options.challenge).toBeInstanceOf(ArrayBuffer);
    expect(options.user.id).toBeInstanceOf(ArrayBuffer);
    expect(bodies("/webauthn/registration-options")).toEqual([{ pin: PIN }]);
    expect(bodies("/webauthn/registrations")[0]).toMatchObject({
      requestId: "reg-1",
      credential: {
        id: "AQID",
        rawId: "AQID",
        response: { clientDataJSON: "Bw", attestationObject: "CA" },
      },
    });
    await waitFor(() =>
      expect(screen.getByText("Aparelho cadastrado")).toBeTruthy(),
    );
  });

  it("cadastro cancelado no aparelho não altera nada", async () => {
    state.pinConfigured = true;
    create.mockRejectedValue(new DOMException("cancelado", "NotAllowedError"));
    render(<Security accountId={ME} onBack={vi.fn()} />);
    fireEvent.click(
      await screen.findByRole("button", { name: "Usar biometria do aparelho" }),
    );
    fireEvent.change(
      screen.getByLabelText("Confirme o PIN para cadastrar este aparelho"),
      { target: { value: PIN } },
    );
    fireEvent.click(
      screen.getByRole("button", { name: "Cadastrar este aparelho" }),
    );
    expect(
      await screen.findByText(
        "Cadastro cancelado no aparelho. Nada foi alterado.",
      ),
    ).toBeTruthy();
    expect(bodies("/webauthn/registrations")).toHaveLength(0);
  });

  it("explica quando o host não é o RP ID (ex.: aberto por 127.0.0.1)", async () => {
    state.pinConfigured = true;
    state.device.rpId = "nimbo.example";
    render(<Security accountId={ME} onBack={vi.fn()} />);
    expect(
      await screen.findByText(
        /abra o app pelo endereço http:\/\/nimbo\.example/,
      ),
    ).toBeTruthy();
    expect(
      screen.queryByRole("button", { name: "Usar biometria do aparelho" }),
    ).toBeNull();
  });
});
