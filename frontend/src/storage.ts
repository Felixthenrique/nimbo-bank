import type { PixKeyType } from "./pix";

// Guardamos só preferências e dados fictícios de exibição: destinatários de exemplo, ocultar o
// saldo e a personalização local do perfil (foto e apelido), separados por conta.
// Nada daqui dá acesso: senha, cookie de sessão e token CSRF nunca vão para o localStorage.
// Chaves antigas (antes do login): o ID da conta lembrado e a lista de contatos compartilhada.
const LEGACY_ACCOUNT_KEY = "nimbo.account";
const LEGACY_CONTACTS_KEY = "nimbo.pixContacts";
const contactsKey = (accountId: string) => `nimbo.pixContacts.${accountId}`;

// O localStorage pode estar bloqueado (modo privado, políticas do navegador);
// nesse caso o app continua funcionando, só não lembra a conta.
function read(key: string): string | null {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function write(key: string, value: string | null) {
  try {
    if (value === null) localStorage.removeItem(key);
    else localStorage.setItem(key, value);
  } catch {
    /* sem persistência */
  }
}

const HIDE_BALANCE_KEY = "nimbo.hideBalance";

export const balanceHidden = () => read(HIDE_BALANCE_KEY) === "1";
export const saveBalanceHidden = (hidden: boolean) =>
  write(HIDE_BALANCE_KEY, hidden ? "1" : null);

/**
 * Apaga o que a versão sem login guardava. O ID salvo nunca dá acesso (a API exige a sessão),
 * mas não deve ficar parecendo uma credencial. Devolve true se havia uma conta antiga lembrada.
 */
export function clearLegacyAccess(): boolean {
  const hadAccount = read(LEGACY_ACCOUNT_KEY) !== null;
  write(LEGACY_ACCOUNT_KEY, null);
  write(LEGACY_CONTACTS_KEY, null);
  return hadAccount;
}

/** Destinatário de exemplo lembrado neste navegador para agilizar a demonstração. */
export interface PixContact {
  name: string;
  keyType: PixKeyType;
  key: string;
}

function isContact(value: unknown): value is PixContact {
  if (typeof value !== "object" || value === null) return false;
  const c = value as Record<string, unknown>;
  return (
    typeof c.name === "string" &&
    typeof c.key === "string" &&
    typeof c.keyType === "string"
  );
}

// Cada conta tem a sua lista: quem entra com outra conta neste navegador não vê os contatos da anterior.
export function savedContacts(accountId: string): PixContact[] {
  try {
    const list: unknown = JSON.parse(read(contactsKey(accountId)) ?? "[]");
    return Array.isArray(list) ? list.filter(isContact) : [];
  } catch {
    return [];
  }
}

export function saveContacts(accountId: string, contacts: PixContact[]) {
  write(contactsKey(accountId), JSON.stringify(contacts));
}

export interface LocalProfile {
  avatar: string | null;
  nickname: string;
}

// A personalização de uma conta não aparece em outra conta de teste.
const profileKey = (id: string) => `nimbo.profile.${id}`;

export function savedProfile(id: string): LocalProfile {
  try {
    const data = JSON.parse(read(profileKey(id)) ?? "{}");
    return {
      avatar:
        typeof data.avatar === "string" &&
        data.avatar.startsWith("data:image/jpeg;base64,") &&
        data.avatar.length <= 200_000
          ? data.avatar
          : null,
      nickname:
        typeof data.nickname === "string" ? data.nickname.slice(0, 40) : "",
    };
  } catch {
    return { avatar: null, nickname: "" };
  }
}

export function saveProfile(id: string, profile: LocalProfile): boolean {
  try {
    localStorage.setItem(profileKey(id), JSON.stringify(profile));
    return true;
  } catch {
    return false;
  }
}
