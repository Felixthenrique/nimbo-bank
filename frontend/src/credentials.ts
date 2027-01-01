// Mesmas regras do servidor (Credentials.java), só para avisar antes de enviar. Quem decide é a API.

export const EMAIL_DOMAIN = "@nimbo.com";
export const MIN_PASSWORD = 8;
export const MAX_PASSWORD = 16;
// O BCrypt usa no máximo 72 bytes; acentos e emojis ocupam mais de um byte cada.
export const MAX_PASSWORD_BYTES = 72;
export const MAX_NAME = 60;

const EMAIL_RE = /^[a-z0-9](?:[a-z0-9._-]{0,38}[a-z0-9])?@nimbo\.(?:com|test)$/;
const NAME_RE = /^[\p{L}\p{M}][\p{L}\p{M} '.-]*$/u;

export function normalizeEmail(raw: string): string {
  return raw.trim().toLowerCase();
}

// Sugere um endereço interno a partir do primeiro nome; pode ser ajustado se já estiver em uso.
export function emailFromName(name: string): string {
  const first = name.trim().split(/\s+/)[0] ?? "";
  const local = first
    .normalize("NFKD")
    .replace(/\p{M}/gu, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ".")
    .replace(/^\.+|\.+$/g, "")
    .slice(0, 40)
    .replace(/\.+$/g, "");
  return local ? local + EMAIL_DOMAIN : "";
}

export function normalizeName(raw: string): string {
  return raw.trim().replace(/\s+/g, " ");
}

const length = (text: string) => [...text].length;
const utf8Bytes = (text: string) => new TextEncoder().encode(text).length;

export function emailProblem(raw: string): string | null {
  const email = normalizeEmail(raw);
  if (!email) return "Informe o e-mail interno da conta.";
  if (!EMAIL_RE.test(email) || email.includes("..")) {
    return "Use um endereço interno @nimbo.com, como lia.cirro@nimbo.com.";
  }
  return null;
}

export function nameProblem(raw: string): string | null {
  const name = normalizeName(raw);
  if (length(name) < 2 || length(name) > MAX_NAME || !NAME_RE.test(name)) {
    return `Use um nome de 2 a ${MAX_NAME} letras (espaço, apóstrofo, hífen e ponto são aceitos).`;
  }
  return null;
}

export function passwordProblem(
  password: string,
  email: string,
): string | null {
  const size = length(password);
  if (size < MIN_PASSWORD || size > MAX_PASSWORD) {
    return `A senha precisa ter de ${MIN_PASSWORD} a ${MAX_PASSWORD} caracteres.`;
  }
  if (utf8Bytes(password) > MAX_PASSWORD_BYTES) {
    return "Senha longa demais: use menos acentos ou emojis (limite de 72 bytes).";
  }
  // eslint-disable-next-line no-control-regex
  if (/[\u0000-\u001f\u007f-\u009f]/.test(password))
    return "A senha não pode ter quebras de linha.";
  if (!password.trim() || /^\d+$/.test(password)) {
    return "A senha não pode ser só números: ela é diferente do PIN de 6 dígitos.";
  }
  if (password.trim().toLowerCase() === normalizeEmail(email))
    return "A senha não pode ser o próprio e-mail.";
  return null;
}
