// Código Pix próprio do simulador, usado no QR Code e no Copia e Cola.
// Não segue o padrão EMV do Banco Central: só o Nimbo entende este formato.
//
//   NIMBO-PIX|1|<tipo>|<chave>|<keyId>|<centavos ou vazio>
//
// O nome do recebedor não vai no código: quem paga vê o nome devolvido pela consulta na API.
// O keyId amarra o código ao cadastro da chave; se ela for recadastrada, o código deixa de valer.

import { isUuid } from "./api";
import { MAX_CENTS } from "./money";
import { parsePixKey, type PixKeyType } from "./pix";

export const CODE_PREFIX = "NIMBO-PIX";
export const CODE_VERSION = "1";
export const MAX_CODE_LENGTH = 256;

const TYPES: readonly PixKeyType[] = ["EMAIL", "CPF", "PHONE", "RANDOM"];

export interface PixCode {
  keyType: PixKeyType;
  key: string;
  keyId: string;
  // Inteiro em centavos; null quando quem paga escolhe o valor.
  amountCents: number | null;
}

export type ParsedCode =
  | { ok: true; code: PixCode }
  | { ok: false; reason: CodeError; message: string };

export type CodeError =
  | "empty"
  | "too_long"
  | "bank"
  | "link"
  | "foreign"
  | "version"
  | "invalid";

const messages: Record<CodeError, string> = {
  empty: "Cole ou leia um código Pix do Nimbo.",
  too_long: "Esse código é longo demais para ser um código do Nimbo.",
  bank: "Esse é um código Pix de banco real. O Nimbo é um simulador e só aceita códigos gerados aqui.",
  link: "Esse QR Code contém um link. Por segurança, o Nimbo não abre links de QR Code.",
  foreign:
    "Esse não é um código Pix do Nimbo. Use um código gerado em Gerar QR Code.",
  version: "Esse código foi gerado por outra versão do Nimbo e não é aceito.",
  invalid:
    "Código Pix do Nimbo inválido ou incompleto. Peça um novo código a quem vai receber.",
};

const fail = (reason: CodeError): ParsedCode => ({
  ok: false,
  reason,
  message: messages[reason],
});

const isValidAmount = (cents: number | null) =>
  cents === null ||
  (Number.isSafeInteger(cents) && cents > 0 && cents <= MAX_CENTS);

/** Monta o código. A chave precisa estar na forma canônica devolvida pela API. */
export function encodePixCode(code: PixCode): string {
  if (!isValidAmount(code.amountCents))
    throw new RangeError(`Valor inválido: ${code.amountCents}`);
  const parsed = parsePixKey(code.key, code.keyType);
  if (!parsed.ok || parsed.value !== code.key)
    throw new RangeError("Chave Pix inválida.");
  if (!isUuid(code.keyId)) throw new RangeError("keyId inválido.");
  const amount = code.amountCents === null ? "" : String(code.amountCents);
  return [
    CODE_PREFIX,
    CODE_VERSION,
    code.keyType,
    code.key,
    code.keyId.toLowerCase(),
    amount,
  ].join("|");
}

/** Valida um código lido ou colado. Nunca segue links nem aceita formatos de outros bancos. */
export function parsePixCode(raw: string): ParsedCode {
  const text = raw.trim();
  if (!text) return fail("empty");
  if (text.length > MAX_CODE_LENGTH) return fail("too_long");
  // Pix real (EMV/BR Code) começa com "000201" e cita o domínio do Banco Central.
  if (/^000201/.test(text) || /br\.gov\.bcb/i.test(text)) return fail("bank");
  if (/^([a-z][a-z0-9+.-]*:|www\.)/i.test(text)) return fail("link");
  if (!text.startsWith(`${CODE_PREFIX}|`)) return fail("foreign");
  // Nada de espaços, quebras de linha ou caracteres de controle dentro do código.
  if (/[\s\p{Cc}]/u.test(text)) return fail("invalid");

  const fields = text.split("|");
  if (fields[1] !== CODE_VERSION)
    return fields.length >= 2 && /^\d+$/.test(fields[1])
      ? fail("version")
      : fail("invalid");
  if (fields.length !== 6) return fail("invalid");

  const [, , type, key, keyId, amount] = fields;
  if (!TYPES.includes(type as PixKeyType)) return fail("invalid");
  const keyType = type as PixKeyType;
  // A chave já precisa vir normalizada; qualquer diferença indica código alterado.
  const parsedKey = parsePixKey(key, keyType);
  if (!parsedKey.ok || parsedKey.value !== key) return fail("invalid");
  if (!isUuid(keyId) || keyId !== keyId.toLowerCase()) return fail("invalid");

  let amountCents: number | null = null;
  if (amount !== "") {
    if (!/^[1-9]\d{0,9}$/.test(amount)) return fail("invalid");
    amountCents = Number(amount);
    if (!isValidAmount(amountCents)) return fail("invalid");
  }
  return { ok: true, code: { keyType, key, keyId, amountCents } };
}
