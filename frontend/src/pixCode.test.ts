import QRCode from "qrcode";
import { describe, expect, it } from "vitest";
import { MAX_CENTS } from "./money";
import {
  MAX_CODE_LENGTH,
  encodePixCode,
  parsePixCode,
  type PixCode,
} from "./pixCode";
import { decodeQrPixels, qrDataUrl } from "./qrImage";

const KEY_ID = "44444444-4444-4444-8444-444444444444";
const code: PixCode = {
  keyType: "EMAIL",
  key: "lia.cirro.1234@nimbo.test",
  keyId: KEY_ID,
  amountCents: 1250,
};

/** Desenha a matriz do QR em pixels RGBA reais, com margem e escala, como numa imagem. */
function render(text: string, scale = 4, margin = 4) {
  const { modules } = QRCode.create(text, { errorCorrectionLevel: "M" });
  const side = (modules.size + margin * 2) * scale;
  const data = new Uint8ClampedArray(side * side * 4).fill(255);
  for (let row = 0; row < modules.size; row++) {
    for (let col = 0; col < modules.size; col++) {
      if (!modules.get(row, col)) continue;
      for (let y = 0; y < scale; y++) {
        for (let x = 0; x < scale; x++) {
          const i =
            (((row + margin) * scale + y) * side + (col + margin) * scale + x) *
            4;
          // Azul noite, a mesma cor usada no QR do app.
          data[i] = 0x26;
          data[i + 1] = 0x36;
          data[i + 2] = 0x4a;
        }
      }
    }
  }
  return { data, side };
}

describe("código Pix do Nimbo", () => {
  it("tem prefixo e versão explícitos, sem nome do recebedor", () => {
    const text = encodePixCode(code);
    expect(text).toBe(
      `NIMBO-PIX|1|EMAIL|lia.cirro.1234@nimbo.test|${KEY_ID}|1250`,
    );
    expect(text).not.toMatch(/Lia Cirro/);
    expect(encodePixCode({ ...code, amountCents: null })).toBe(
      `NIMBO-PIX|1|EMAIL|lia.cirro.1234@nimbo.test|${KEY_ID}|`,
    );
  });

  it.each<PixCode>([
    code,
    { ...code, amountCents: null },
    { keyType: "CPF", key: "12345678909", keyId: KEY_ID, amountCents: 1 },
    {
      keyType: "PHONE",
      key: "+5511900000001",
      keyId: KEY_ID,
      amountCents: MAX_CENTS,
    },
    {
      keyType: "RANDOM",
      key: "56dbb96e-b8ce-4cf8-a540-88bef44d51de",
      keyId: KEY_ID,
      amountCents: 99,
    },
  ])("ida e volta por QR Code em pixels reais: %o", (original) => {
    const text = encodePixCode(original);
    const { data, side } = render(text);
    const read = decodeQrPixels(data, side, side);
    expect(read).toBe(text);
    expect(parsePixCode(read!)).toEqual({ ok: true, code: original });
  });

  it("lê o QR mesmo com cores invertidas", () => {
    const text = encodePixCode(code);
    const { data, side } = render(text);
    for (let i = 0; i < data.length; i += 4) {
      data[i] = 255 - data[i];
      data[i + 1] = 255 - data[i + 1];
      data[i + 2] = 255 - data[i + 2];
    }
    expect(decodeQrPixels(data, side, side)).toBe(text);
  });

  it("imagem sem QR não devolve nada", () => {
    const blank = new Uint8ClampedArray(64 * 64 * 4).fill(255);
    expect(decodeQrPixels(blank, 64, 64)).toBeNull();
  });

  it("gera a imagem PNG localmente", async () => {
    expect(await qrDataUrl(encodePixCode(code))).toMatch(
      /^data:image\/png;base64,/,
    );
  });

  it("mantém centavos como inteiro, sem ponto flutuante", () => {
    const parsed = parsePixCode(
      `NIMBO-PIX|1|EMAIL|lia@nimbo.test|${KEY_ID}|1999`,
    );
    expect(parsed).toMatchObject({ ok: true, code: { amountCents: 1999 } });
    for (const amount of [
      "19.99",
      "19,99",
      "0",
      "0100",
      "-5",
      "1e3",
      " 12",
      String(MAX_CENTS + 1),
      "99999999999",
    ]) {
      expect(
        parsePixCode(`NIMBO-PIX|1|EMAIL|lia@nimbo.test|${KEY_ID}|${amount}`).ok,
        amount,
      ).toBe(false);
    }
    expect(() => encodePixCode({ ...code, amountCents: 12.5 })).toThrow(
      RangeError,
    );
    expect(() => encodePixCode({ ...code, amountCents: 0 })).toThrow(
      RangeError,
    );
  });

  it("recusa Pix de banco real, links e textos genéricos", () => {
    // Estrutura no estilo EMV, com dados inventados: basta para ser reconhecida e recusada.
    const emv =
      "00020126330014br.gov.bcb.pix0111123456789095204000053039865802BR5909FULANO DE6009SAO PAULO6304ABCD";
    expect(parsePixCode(emv)).toMatchObject({ ok: false, reason: "bank" });
    expect(parsePixCode("https://nimbo.example/pagar")).toMatchObject({
      ok: false,
      reason: "link",
    });
    expect(parsePixCode("javascript:alert(1)")).toMatchObject({
      ok: false,
      reason: "link",
    });
    expect(parsePixCode("www.example.com")).toMatchObject({
      ok: false,
      reason: "link",
    });
    expect(parsePixCode("Olá, mundo")).toMatchObject({
      ok: false,
      reason: "foreign",
    });
    expect(
      parsePixCode("nimbo-pix|1|EMAIL|lia@nimbo.test|" + KEY_ID + "|"),
    ).toMatchObject({ reason: "foreign" });
    expect(parsePixCode("   ")).toMatchObject({ ok: false, reason: "empty" });
    expect(
      parsePixCode("NIMBO-PIX|" + "x".repeat(MAX_CODE_LENGTH)),
    ).toMatchObject({ reason: "too_long" });
  });

  it("recusa versão desconhecida e campos inválidos", () => {
    const ok = `NIMBO-PIX|1|EMAIL|lia@nimbo.test|${KEY_ID}|`;
    expect(parsePixCode(ok).ok).toBe(true);
    // Espaços nas pontas vêm de cópias e são ignorados; no meio, não.
    expect(parsePixCode(`\n ${ok} \n`).ok).toBe(true);

    expect(parsePixCode(ok.replace("|1|", "|2|"))).toMatchObject({
      reason: "version",
    });
    const invalid = [
      ok.replace("|1|", "|v1|"),
      ok.replace("EMAIL", "BOLETO"),
      ok.replace("lia@nimbo.test", "lia@gmail.com"),
      ok.replace("lia@nimbo.test", "LIA@nimbo.test"),
      ok.replace(KEY_ID, "nao-e-uuid"),
      ok.replace(KEY_ID, "ABCDEF12-3456-4789-8ABC-DEF123456789"),
      ok.replace(KEY_ID, ""),
      `NIMBO-PIX|1|CPF|12345678900|${KEY_ID}|`,
      `NIMBO-PIX|1|CPF|123.456.789-09|${KEY_ID}|`,
      `NIMBO-PIX|1|PHONE|11900000001|${KEY_ID}|`,
      `NIMBO-PIX|1|RANDOM|abc|${KEY_ID}|`,
      `NIMBO-PIX|1|EMAIL|lia@nimbo.test|${KEY_ID}`,
      `${ok}|extra`,
      ok.replace("lia@", "lia @"),
      ok.replace("|1|", "|1|\u0000"),
      "NIMBO-PIX|",
    ];
    for (const text of invalid)
      expect(parsePixCode(text), text).toMatchObject({
        ok: false,
        reason: "invalid",
      });
  });
});
