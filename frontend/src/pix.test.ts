import { describe, expect, it } from "vitest";
import { detectKeyType, formatPixKey, isValidCpf, parsePixKey } from "./pix";

// Valores sintéticos, os mesmos do PixKeysTest.java, para manter as duas pontas alinhadas.
const AMBIGUOUS = "11900000083";

describe("detectKeyType", () => {
  it.each([
    ["ana@nimbo.test", "EMAIL"],
    ["  Ana.Cirro@Nimbo.TEST ", "EMAIL"],
    ["naoeemail@", "EMAIL"],
    ["123.456.789-09", "CPF"],
    ["12345678909", "CPF"],
    ["98765432100", "CPF"],
    ["+55 11 98765-4321", "PHONE"],
    ["(11) 98765-4321", "PHONE"],
    ["11987654321", "PHONE"],
    ["5511987654321", "PHONE"],
    ["56dbb96e-b8ce-4cf8-a540-88bef44d51de", "RANDOM"],
    ["56DBB96E-B8CE-4CF8-A540-88BEF44D51DE", "RANDOM"],
  ])('"%s" → %s', (raw, type) => {
    expect(detectKeyType(raw)).toEqual([type]);
  });

  it("11 dígitos válidos como CPF e celular são ambíguos", () => {
    expect(detectKeyType(AMBIGUOUS)).toEqual(["CPF", "PHONE"]);
    const parsed = parsePixKey(AMBIGUOUS);
    expect(parsed).toMatchObject({ ok: false, reason: "ambiguous" });
    expect(parsePixKey(AMBIGUOUS, "CPF")).toEqual({
      ok: true,
      type: "CPF",
      value: AMBIGUOUS,
    });
    expect(parsePixKey(AMBIGUOUS, "PHONE")).toEqual({
      ok: true,
      type: "PHONE",
      value: `+55${AMBIGUOUS}`,
    });
  });

  it.each(["", "   ", "abc", "1234", "11111111111", "12345678900", "1199"])(
    'não reconhece "%s"',
    (raw) => {
      expect(detectKeyType(raw)).toEqual([]);
      expect(parsePixKey(raw).ok).toBe(false);
    },
  );
});

describe("parsePixKey", () => {
  it.each([
    ["  Ana.Cirro@Nimbo.TEST ", "EMAIL", "ana.cirro@nimbo.test"],
    ["teste@example.com", "EMAIL", "teste@example.com"],
    ["123.456.789-09", "CPF", "12345678909"],
    ["+55 (11) 98765-4321", "PHONE", "+5511987654321"],
    ["11 98765-4321", "PHONE", "+5511987654321"],
    ["55 11 987654321", "PHONE", "+5511987654321"],
    [
      "56DBB96E-B8CE-4CF8-A540-88BEF44D51DE",
      "RANDOM",
      "56dbb96e-b8ce-4cf8-a540-88bef44d51de",
    ],
  ])('normaliza "%s"', (raw, type, value) => {
    expect(parsePixKey(raw)).toEqual({ ok: true, type, value });
  });

  it.each([
    ["ana@gmail.com", "EMAIL", /e-mail de teste/],
    ["ana@empresa.com.br", "EMAIL", /e-mail de teste/],
    ["ana @nimbo.test", "EMAIL", /inválido/],
    ["123.456.789-00", "CPF", /verificadores/],
    ["000.000.000-00", "CPF", /CPF inválido/],
    ["+55 11 8765-4321", "PHONE", /Celular inválido/],
    ["+55 01 98765-4321", "PHONE", /Celular inválido/],
    ["+11987654321", "PHONE", /Celular inválido/],
    ["11987654321", "RANDOM", /aleatória inválida/],
  ] as const)('recusa "%s" como %s', (raw, type, message) => {
    const parsed = parsePixKey(raw, type);
    expect(parsed.ok).toBe(false);
    if (!parsed.ok) expect(parsed.message).toMatch(message);
  });

  it("respeita o tamanho máximo de e-mail", () => {
    const domain = "@nimbo.test";
    expect(parsePixKey("a".repeat(77 - domain.length) + domain).ok).toBe(true);
    expect(parsePixKey("a".repeat(78 - domain.length) + domain).ok).toBe(false);
  });
});

describe("formatação", () => {
  it("formata CPF e celular para exibição", () => {
    expect(formatPixKey("CPF", "12345678909")).toBe("123.456.789-09");
    expect(formatPixKey("PHONE", "+5511987654321")).toBe("+55 (11) 98765-4321");
    expect(formatPixKey("EMAIL", "ana@nimbo.test")).toBe("ana@nimbo.test");
  });

  it("confere dígitos do CPF", () => {
    expect(isValidCpf("12345678909")).toBe(true);
    expect(isValidCpf("12345678900")).toBe(false);
    expect(isValidCpf("22222222222")).toBe(false);
  });
});
