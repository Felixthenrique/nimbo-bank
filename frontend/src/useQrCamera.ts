import { useCallback, useEffect, useRef, useState } from "react";
import { decodeQrFrom } from "./qrImage";

export type CameraState = "idle" | "starting" | "live" | "error";

const SCAN_INTERVAL_MS = 200;

function cameraMessage(error: unknown): string {
  const name =
    error instanceof DOMException || error instanceof Error ? error.name : "";
  if (name === "NotAllowedError" || name === "SecurityError") {
    return "Permissão da câmera recusada. Libere o acesso nas configurações do navegador ou carregue uma imagem do QR Code.";
  }
  if (name === "NotFoundError" || name === "OverconstrainedError") {
    return "Nenhuma câmera encontrada. Carregue uma imagem do QR Code.";
  }
  if (name === "NotReadableError") {
    return "A câmera está em uso por outro aplicativo. Feche-o ou carregue uma imagem do QR Code.";
  }
  return "Não foi possível ligar a câmera. Carregue uma imagem do QR Code.";
}

/**
 * Câmera local para ler QR Code. Só liga com start(), chamado a partir de um clique,
 * e desliga ao reconhecer um código, ao chamar stop(), ao esconder a aba ou ao desmontar.
 */
export function useQrCamera(onText: (text: string) => void) {
  const videoRef = useRef<HTMLVideoElement>(null);
  const stream = useRef<MediaStream | null>(null);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  // Cada start() abre uma sessão; respostas de sessões antigas são descartadas.
  const session = useRef(0);
  const onTextRef = useRef(onText);
  onTextRef.current = onText;
  const [state, setState] = useState<CameraState>("idle");
  const [error, setError] = useState<string | null>(null);

  const release = useCallback(() => {
    session.current++;
    clearTimeout(timer.current);
    stream.current?.getTracks().forEach((track) => track.stop());
    stream.current = null;
    if (videoRef.current) videoRef.current.srcObject = null;
  }, []);

  const stop = useCallback(() => {
    release();
    setState("idle");
  }, [release]);

  const start = useCallback(async () => {
    release();
    const id = session.current;
    setError(null);
    if (!navigator.mediaDevices?.getUserMedia) {
      setError(
        "Câmera indisponível neste navegador ou fora de uma conexão segura. Carregue uma imagem do QR Code.",
      );
      setState("error");
      return;
    }
    setState("starting");
    let media: MediaStream;
    try {
      media = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: { ideal: "environment" } },
        audio: false,
      });
    } catch (e) {
      if (id === session.current) {
        setError(cameraMessage(e));
        setState("error");
      }
      return;
    }
    // A tela pode ter sido fechada enquanto o navegador pedia permissão.
    if (id !== session.current || !videoRef.current) {
      media.getTracks().forEach((track) => track.stop());
      return;
    }
    stream.current = media;
    const video = videoRef.current;
    video.srcObject = media;
    await video.play().catch(() => undefined);
    if (id !== session.current) return;
    setState("live");

    const canvas = document.createElement("canvas");
    const scan = () => {
      if (id !== session.current) return;
      if (video.readyState >= 2) {
        const text = decodeQrFrom(
          video,
          video.videoWidth,
          video.videoHeight,
          canvas,
        );
        if (text) {
          stop();
          onTextRef.current(text);
          return;
        }
      }
      timer.current = setTimeout(scan, SCAN_INTERVAL_MS);
    };
    scan();
  }, [release, stop]);

  useEffect(() => {
    const onHidden = () => {
      // Também cancela um pedido de permissão em andamento.
      if (document.hidden && session.current > 0) stop();
    };
    document.addEventListener("visibilitychange", onHidden);
    return () => {
      document.removeEventListener("visibilitychange", onHidden);
      release();
    };
  }, [release, stop]);

  return { videoRef, state, error, start, stop };
}
