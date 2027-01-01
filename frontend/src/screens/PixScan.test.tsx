// @vitest-environment jsdom
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PixScan } from "./PixScan";
import { decodeQrFrom, readQrFromFile } from "../qrImage";
import { withCsrf } from "../testing/csrf";

// O jsdom não desenha vídeo; a leitura de cada quadro é simulada.
vi.mock("../qrImage", async (original) => ({
  ...(await original<typeof import("../qrImage")>()),
  decodeQrFrom: vi.fn(() => null),
}));

const KEY_ID = "44444444-4444-4444-8444-444444444444";
const VALID = `NIMBO-PIX|1|EMAIL|lia@nimbo.test|${KEY_ID}|1250`;

function fakeStream() {
  const track = { stop: vi.fn() };
  return {
    track,
    stream: { getTracks: () => [track] } as unknown as MediaStream,
  };
}

let getUserMedia: ReturnType<typeof vi.fn>;
const fetchMock = vi.fn();

function setup(readFile?: (file: File) => Promise<string | null>) {
  const props = { onBack: vi.fn(), onCode: vi.fn(), onPaste: vi.fn() };
  const view = render(<PixScan {...props} readFile={readFile} />);
  return { ...props, ...view };
}

beforeEach(() => {
  vi.useFakeTimers();
  getUserMedia = vi.fn();
  vi.stubGlobal("fetch", withCsrf(fetchMock));
  Object.defineProperty(navigator, "mediaDevices", {
    value: { getUserMedia },
    configurable: true,
  });
  vi.spyOn(HTMLMediaElement.prototype, "play").mockResolvedValue(undefined);
  vi.spyOn(HTMLMediaElement.prototype, "readyState", "get").mockReturnValue(4);
  vi.mocked(decodeQrFrom).mockReturnValue(null);
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const startCamera = async () => {
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Usar câmera" }));
  });
};

describe("Ler QR Code", () => {
  it("não liga a câmera sem clique explícito e mantém a opção de arquivo", () => {
    setup();
    expect(getUserMedia).not.toHaveBeenCalled();
    expect(
      screen.getByRole("button", { name: /Carregar imagem/ }),
    ).toBeTruthy();
    expect(screen.getByTestId("qr-file").getAttribute("accept")).toBe(
      "image/png,image/jpeg",
    );
  });

  it("pede a câmera traseira, sem áudio, e desliga ao parar", async () => {
    const { stream, track } = fakeStream();
    getUserMedia.mockResolvedValue(stream);
    setup();
    await startCamera();

    expect(getUserMedia).toHaveBeenCalledWith({
      video: { facingMode: { ideal: "environment" } },
      audio: false,
    });
    expect(
      screen.getByText("Aponte para o QR Code gerado no Nimbo."),
    ).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Parar câmera" }));
    expect(track.stop).toHaveBeenCalledOnce();
    expect(screen.getByRole("button", { name: "Usar câmera" })).toBeTruthy();
  });

  it("explica a permissão recusada e continua oferecendo o arquivo", async () => {
    getUserMedia.mockRejectedValue(
      new DOMException("negado", "NotAllowedError"),
    );
    setup();
    await startCamera();

    expect(screen.getByRole("alert").textContent).toMatch(
      /Permissão da câmera recusada/,
    );
    expect(
      screen.getByRole("button", { name: /Carregar imagem/ }),
    ).toBeTruthy();
    expect(screen.getByRole("button", { name: "Usar câmera" })).toBeTruthy();
  });

  it("avisa quando o navegador não oferece câmera", async () => {
    Object.defineProperty(navigator, "mediaDevices", {
      value: undefined,
      configurable: true,
    });
    setup();
    await startCamera();
    expect(screen.getByRole("alert").textContent).toMatch(
      /Câmera indisponível/,
    );
  });

  it("desliga a câmera ao reconhecer um código válido", async () => {
    const { stream, track } = fakeStream();
    getUserMedia.mockResolvedValue(stream);
    const { onCode } = setup();
    await startCamera();

    vi.mocked(decodeQrFrom).mockReturnValue(VALID);
    await act(async () => {
      vi.advanceTimersByTime(250);
    });
    expect(track.stop).toHaveBeenCalledOnce();
    expect(onCode).toHaveBeenCalledWith({
      keyType: "EMAIL",
      key: "lia@nimbo.test",
      keyId: KEY_ID,
      amountCents: 1250,
    });
  });

  it("não abre links lidos do QR e recusa Pix de banco real", async () => {
    const { stream, track } = fakeStream();
    getUserMedia.mockResolvedValue(stream);
    const open = vi.spyOn(window, "open").mockReturnValue(null);
    const before = window.location.href;
    const { onCode } = setup();
    await startCamera();

    vi.mocked(decodeQrFrom).mockReturnValue("https://nimbo.example/pagar");
    await act(async () => {
      vi.advanceTimersByTime(250);
    });
    expect(screen.getByRole("alert").textContent).toMatch(/não abre links/);
    expect(track.stop).toHaveBeenCalledOnce();
    expect(open).not.toHaveBeenCalled();
    expect(window.location.href).toBe(before);
    expect(onCode).not.toHaveBeenCalled();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("desliga a câmera ao sair da tela", async () => {
    const { stream, track } = fakeStream();
    getUserMedia.mockResolvedValue(stream);
    const { unmount } = setup();
    await startCamera();
    unmount();
    expect(track.stop).toHaveBeenCalledOnce();
  });

  it("desliga a câmera que chega depois de a tela ser fechada", async () => {
    const { stream, track } = fakeStream();
    let grant!: (s: MediaStream) => void;
    getUserMedia.mockReturnValue(new Promise((resolve) => (grant = resolve)));
    const { unmount } = setup();
    await startCamera();
    unmount();
    await act(async () => grant(stream));
    expect(track.stop).toHaveBeenCalledOnce();
  });

  it("desliga a câmera quando a aba fica oculta", async () => {
    const { stream, track } = fakeStream();
    getUserMedia.mockResolvedValue(stream);
    setup();
    await startCamera();
    vi.spyOn(document, "hidden", "get").mockReturnValue(true);
    act(() => {
      document.dispatchEvent(new Event("visibilitychange"));
    });
    expect(track.stop).toHaveBeenCalledOnce();
  });

  it("lê um código de imagem escolhida pelo usuário", async () => {
    const readFile = vi
      .fn()
      .mockResolvedValueOnce(VALID)
      .mockResolvedValueOnce(null);
    const { onCode } = setup(readFile);
    const input = screen.getByTestId("qr-file");
    const file = new File(["png"], "qr.png", { type: "image/png" });

    await act(async () => {
      fireEvent.change(input, { target: { files: [file] } });
    });
    expect(readFile).toHaveBeenCalledWith(file);
    expect(onCode).toHaveBeenCalledOnce();

    await act(async () => {
      fireEvent.change(input, { target: { files: [file] } });
    });
    expect(screen.getByRole("alert").textContent).toMatch(
      /Nenhum QR Code encontrado/,
    );
  });

  it("o leitor de arquivo recusa formatos fora de PNG e JPG", async () => {
    await expect(
      readQrFromFile(new File(["gif"], "qr.gif", { type: "image/gif" })),
    ).rejects.toThrow(/PNG ou JPG/);
    const huge = new File([new Uint8Array(8 * 1024 * 1024 + 1)], "qr.png", {
      type: "image/png",
    });
    await expect(readQrFromFile(huge)).rejects.toThrow(/8 MB/);
  });

  it("leva ao Copia e Cola", () => {
    const { onPaste } = setup();
    fireEvent.click(screen.getByRole("button", { name: /Pix Copia e Cola/ }));
    expect(onPaste).toHaveBeenCalledOnce();
  });
});
