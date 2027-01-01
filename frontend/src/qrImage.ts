// Leitura e geração de QR Code inteiramente no navegador, sem serviços externos.
import jsQR from "jsqr";
import QRCode from "qrcode";

export const ACCEPTED_IMAGES = ["image/png", "image/jpeg"];
export const MAX_IMAGE_BYTES = 8 * 1024 * 1024;
// Imagens grandes são reduzidas antes da leitura; o QR continua legível e a leitura fica rápida.
const MAX_SIDE = 1024;

/** Procura um QR Code nos pixels RGBA. Devolve o texto ou null. */
export function decodeQrPixels(
  data: Uint8ClampedArray,
  width: number,
  height: number,
): string | null {
  const result = jsQR(data, width, height, {
    inversionAttempts: "attemptBoth",
  });
  return result ? result.data : null;
}

/** Desenha a fonte num canvas reduzido e tenta ler o QR Code. */
export function decodeQrFrom(
  source: CanvasImageSource,
  width: number,
  height: number,
  canvas: HTMLCanvasElement = document.createElement("canvas"),
): string | null {
  if (!width || !height) return null;
  const scale = Math.min(1, MAX_SIDE / Math.max(width, height));
  canvas.width = Math.round(width * scale);
  canvas.height = Math.round(height * scale);
  const context = canvas.getContext("2d", { willReadFrequently: true });
  if (!context) return null;
  context.drawImage(source, 0, 0, canvas.width, canvas.height);
  const image = context.getImageData(0, 0, canvas.width, canvas.height);
  return decodeQrPixels(image.data, image.width, image.height);
}

export class ImageReadError extends Error {}

/** Lê um QR Code de um arquivo PNG ou JPG escolhido pelo usuário. */
export async function readQrFromFile(file: File): Promise<string | null> {
  if (!ACCEPTED_IMAGES.includes(file.type))
    throw new ImageReadError("Escolha uma imagem PNG ou JPG.");
  if (file.size > MAX_IMAGE_BYTES)
    throw new ImageReadError("A imagem passa de 8 MB. Escolha uma menor.");
  const url = URL.createObjectURL(file);
  try {
    const image = new Image();
    image.src = url;
    await image.decode().catch(() => {
      throw new ImageReadError("Não foi possível abrir essa imagem.");
    });
    return decodeQrFrom(image, image.naturalWidth, image.naturalHeight);
  } finally {
    URL.revokeObjectURL(url);
  }
}

/** Imagem PNG (data URL) do QR Code, em azul noite sobre branco para manter bom contraste. */
export function qrDataUrl(text: string): Promise<string> {
  return QRCode.toDataURL(text, {
    errorCorrectionLevel: "M",
    // Zona de silêncio de 4 módulos, o mínimo recomendado para leitura confiável.
    margin: 4,
    width: 320,
    color: { dark: "#26364aff", light: "#ffffffff" },
  });
}
