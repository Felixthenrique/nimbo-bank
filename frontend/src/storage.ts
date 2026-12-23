import type { PixKeyType } from './pix';

// Guardamos só o ID da conta de teste, os destinatários de exemplo (nomes e chaves fictícios)
// a preferência de ocultar o saldo e a personalização local do perfil.
// A foto e o apelido ficam neste navegador; nenhuma senha é armazenada aqui.
const ACCOUNT_KEY = 'nimbo.account';
const CONTACTS_KEY = 'nimbo.pixContacts';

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

const HIDE_BALANCE_KEY = 'nimbo.hideBalance';

export const savedAccount = () => read(ACCOUNT_KEY);
export const balanceHidden = () => read(HIDE_BALANCE_KEY) === '1';
export const saveBalanceHidden = (hidden: boolean) => write(HIDE_BALANCE_KEY, hidden ? '1' : null);
export const saveAccount = (id: string | null) => write(ACCOUNT_KEY, id);

/** Destinatário de exemplo lembrado neste navegador para agilizar a demonstração. */
export interface PixContact {
  name: string;
  keyType: PixKeyType;
  key: string;
}

function isContact(value: unknown): value is PixContact {
  if (typeof value !== 'object' || value === null) return false;
  const c = value as Record<string, unknown>;
  return typeof c.name === 'string' && typeof c.key === 'string' && typeof c.keyType === 'string';
}

export function savedContacts(): PixContact[] {
  try {
    const list: unknown = JSON.parse(read(CONTACTS_KEY) ?? '[]');
    return Array.isArray(list) ? list.filter(isContact) : [];
  } catch {
    return [];
  }
}

export function saveContacts(contacts: PixContact[]) {
  write(CONTACTS_KEY, JSON.stringify(contacts));
}

export interface LocalProfile {
  avatar: string | null;
  nickname: string;
}

// A personalização de uma conta não aparece em outra conta de teste.
const profileKey = (id: string) => `nimbo.profile.${id}`;

export function savedProfile(id: string): LocalProfile {
  try {
    const data = JSON.parse(read(profileKey(id)) ?? '{}');
    return {
      avatar: typeof data.avatar === 'string' && data.avatar.startsWith('data:image/jpeg;base64,') && data.avatar.length <= 200_000 ? data.avatar : null,
      nickname: typeof data.nickname === 'string' ? data.nickname.slice(0, 40) : '',
    };
  } catch {
    return { avatar: null, nickname: '' };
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
