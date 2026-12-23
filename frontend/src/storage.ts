import type { PixKeyType } from './pix';

// Guardamos só o ID da conta de teste e os destinatários de exemplo (nomes e chaves fictícios).
// Nenhum dado pessoal ou senha passa por aqui.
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

export const savedAccount = () => read(ACCOUNT_KEY);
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
