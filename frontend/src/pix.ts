// Regras de chave Pix do simulador, iguais às do backend (PixKeys.java).
// A validação é só de formato: não conferimos titularidade nem consultamos serviços externos.

export type PixKeyType = "EMAIL" | "CPF" | "PHONE" | "RANDOM";

export const keyTypeLabel: Record<PixKeyType, string> = {
  EMAIL: "E-mail",
  CPF: "CPF",
  PHONE: "Celular",
  RANDOM: "Chave aleatória",
};

export const MAX_EMAIL_LENGTH = 77;
export const MAX_DESCRIPTION = 140;

// Só domínios reservados para testes (RFC 2606 e RFC 6761), para evitar e-mails reais.
const TEST_SUFFIXES = [".test", ".example", ".invalid", ".localhost"];
const TEST_DOMAINS = ["example.com", "example.net", "example.org"];

const EMAIL_RE =
  /^[a-z0-9._%+-]+@[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+$/;
const UUID_RE =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const CPF_FORMATTED = /^\d{3}\.\d{3}\.\d{3}-\d{2}$/;
const CPF_DIGITS = /^\d{11}$/;
const NUMERIC = /^[\d\s().+-]+$/;
const MOBILE = /^[1-9]{2}9\d{8}$/;

const digitsOf = (text: string) => text.replace(/\D/g, "");

export function isValidCpf(digits: string): boolean {
  if (!CPF_DIGITS.test(digits) || /^(\d)\1{10}$/.test(digits)) return false;
  const check = (length: number) => {
    let sum = 0;
    for (let i = 0; i < length; i++)
      sum += Number(digits[i]) * (length + 1 - i);
    const rest = (sum * 10) % 11;
    return rest === 10 ? 0 : rest;
  };
  return check(9) === Number(digits[9]) && check(10) === Number(digits[10]);
}

/**
 * Tipos possíveis para o texto digitado. Vazio quando nada é reconhecido; dois tipos quando
 * 11 dígitos sem formatação valem tanto como CPF quanto como celular.
 */
export function detectKeyType(raw: string): PixKeyType[] {
  const text = raw.trim();
  if (!text) return [];
  if (text.includes("@")) return ["EMAIL"];
  if (UUID_RE.test(text)) return ["RANDOM"];
  if (CPF_FORMATTED.test(text)) return ["CPF"];
  if (!NUMERIC.test(text)) return [];
  const digits = digitsOf(text);
  if (text.startsWith("+") || text.includes("(") || digits.length === 13)
    return ["PHONE"];
  if (digits.length === 11) {
    const types: PixKeyType[] = [];
    if (isValidCpf(digits)) types.push("CPF");
    if (MOBILE.test(digits)) types.push("PHONE");
    return types;
  }
  return [];
}

export type ParsedKey =
  | { ok: true; type: PixKeyType; value: string }
  | {
      ok: false;
      reason: "empty" | "unknown" | "ambiguous" | "invalid";
      message: string;
    };

/** Valida e normaliza. Sem tipo informado, usa a detecção; entradas ambíguas pedem o tipo. */
export function parsePixKey(raw: string, type?: PixKeyType | null): ParsedKey {
  const text = raw.trim();
  if (!text)
    return { ok: false, reason: "empty", message: "Informe uma chave Pix." };
  if (!type) {
    const types = detectKeyType(text);
    if (types.length === 0) {
      return {
        ok: false,
        reason: "unknown",
        message:
          "Formato não reconhecido. Use e-mail, CPF, celular com DDD ou chave aleatória.",
      };
    }
    if (types.length > 1) {
      return {
        ok: false,
        reason: "ambiguous",
        message:
          "Esses 11 dígitos podem ser um CPF ou um celular. Escolha o tipo da chave.",
      };
    }
    type = types[0];
  }
  const result = normalize(type, text);
  return typeof result === "string"
    ? { ok: true, type, value: result }
    : { ok: false, reason: "invalid", message: result.error };
}

function normalize(type: PixKeyType, text: string): string | { error: string } {
  switch (type) {
    case "EMAIL": {
      const email = text.toLowerCase();
      if (email.length > MAX_EMAIL_LENGTH || !EMAIL_RE.test(email))
        return { error: "E-mail inválido." };
      const domain = email.slice(email.indexOf("@") + 1);
      if (
        !TEST_DOMAINS.includes(domain) &&
        !TEST_SUFFIXES.some((s) => domain.endsWith(s))
      ) {
        return {
          error:
            "Use um e-mail de teste, como nome@nimbo.test. E-mails reais não são aceitos.",
        };
      }
      return email;
    }
    case "CPF": {
      if (!CPF_FORMATTED.test(text) && !CPF_DIGITS.test(text)) {
        return { error: "O CPF precisa ter 11 dígitos, como 123.456.789-09." };
      }
      const digits = digitsOf(text);
      return isValidCpf(digits)
        ? digits
        : { error: "CPF inválido: os dígitos verificadores não conferem." };
    }
    case "PHONE": {
      const digits = NUMERIC.test(text) ? digitsOf(text) : "";
      let national = "";
      if (digits.length === 13 && digits.startsWith("55"))
        national = digits.slice(2);
      else if (digits.length === 11 && !text.startsWith("+")) national = digits;
      if (!MOBILE.test(national)) {
        return {
          error:
            "Celular inválido. Use +55, DDD e 9 dígitos, como +55 11 90000-0001.",
        };
      }
      return `+55${national}`;
    }
    case "RANDOM":
      return UUID_RE.test(text)
        ? text.toLowerCase()
        : { error: "Chave aleatória inválida." };
  }
}

/** Forma de exibição: CPF com pontos e traço, celular com DDD entre parênteses. */
export function formatPixKey(type: PixKeyType, value: string): string {
  if (type === "CPF" && CPF_DIGITS.test(value)) {
    return `${value.slice(0, 3)}.${value.slice(3, 6)}.${value.slice(6, 9)}-${value.slice(9)}`;
  }
  if (type === "PHONE" && /^\+55\d{11}$/.test(value)) {
    return `+55 (${value.slice(3, 5)}) ${value.slice(5, 10)}-${value.slice(10)}`;
  }
  return value;
}
