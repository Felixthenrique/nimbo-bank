import { useRef, useState, type ChangeEvent } from "react";
import { Icon } from "../components/Icon";
import { TopBar } from "../components/TopBar";
import { parsePixCode, type PixCode } from "../pixCode";
import { ACCEPTED_IMAGES, ImageReadError, readQrFromFile } from "../qrImage";
import { useQrCamera } from "../useQrCamera";

interface Props {
  onBack: () => void;
  onCode: (code: PixCode) => void;
  onPaste: () => void;
  // Injetável nos testes, onde o jsdom não desenha imagens.
  readFile?: (file: File) => Promise<string | null>;
}

/** Lê um QR Code do Nimbo pela câmera (só após clique) ou por uma imagem PNG/JPG. */
export function PixScan({
  onBack,
  onCode,
  onPaste,
  readFile = readQrFromFile,
}: Props) {
  const [error, setError] = useState<string | null>(null);
  const [reading, setReading] = useState(false);
  const fileInput = useRef<HTMLInputElement>(null);

  // O texto lido é só validado; links ou outros conteúdos nunca são abertos.
  function handleText(text: string) {
    const parsed = parsePixCode(text);
    if (parsed.ok) onCode(parsed.code);
    else setError(parsed.message);
  }

  const camera = useQrCamera(handleText);
  const live = camera.state === "live" || camera.state === "starting";

  async function pickFile(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    event.target.value = "";
    if (!file) return;
    camera.stop();
    setError(null);
    setReading(true);
    try {
      const text = await readFile(file);
      if (text === null)
        setError(
          "Nenhum QR Code encontrado na imagem. Tente uma foto mais nítida e de frente.",
        );
      else handleText(text);
    } catch (e) {
      setError(
        e instanceof ImageReadError
          ? e.message
          : "Não foi possível ler essa imagem.",
      );
    } finally {
      setReading(false);
    }
  }

  return (
    <main className="screen">
      <TopBar title="Ler QR Code" onBack={onBack} />

      <div className={`scanner ${live ? "is-live" : ""}`}>
        {/* O vídeo fica sempre montado para a câmera ter onde aparecer assim que ligar. */}
        <video
          ref={camera.videoRef}
          className="scanner__video"
          muted
          playsInline
          aria-label="Imagem da câmera"
        />
        {live ? (
          <span className="scanner__frame" aria-hidden="true" />
        ) : (
          <div className="scanner__idle">
            <Icon name="scan" size={40} />
            <p>
              A câmera só é ligada quando você tocar em Usar câmera, e desliga
              ao ler o código.
            </p>
          </div>
        )}
      </div>

      {camera.state === "live" && (
        <p className="hint center" role="status">
          Aponte para o QR Code gerado no Nimbo.
        </p>
      )}
      {(error ?? camera.error) && (
        <p className="alert alert--error" role="alert">
          {error ?? camera.error}
        </p>
      )}

      <div className="stack">
        {live ? (
          <button className="btn btn--primary" onClick={camera.stop}>
            <Icon name="cameraOff" size={20} />
            Parar câmera
          </button>
        ) : (
          <button
            className="btn btn--primary"
            onClick={() => {
              setError(null);
              void camera.start();
            }}
          >
            <Icon name="camera" size={20} />
            Usar câmera
          </button>
        )}
        <button
          className="btn btn--secondary"
          onClick={() => fileInput.current?.click()}
          disabled={reading}
        >
          <Icon name="image" size={20} />
          {reading ? "Lendo imagem…" : "Carregar imagem"}
        </button>
        <input
          ref={fileInput}
          type="file"
          accept={ACCEPTED_IMAGES.join(",")}
          onChange={pickFile}
          hidden
          data-testid="qr-file"
        />
        <button className="btn btn--ghost" onClick={onPaste}>
          <Icon name="paste" size={20} />
          Pix Copia e Cola
        </button>
      </div>

      <p className="hint center">
        Imagens PNG ou JPG. Só códigos gerados no Nimbo são aceitos. Códigos Pix
        de bancos reais e links são recusados. A leitura acontece neste
        aparelho, sem enviar a imagem a nenhum serviço.
      </p>
    </main>
  );
}
