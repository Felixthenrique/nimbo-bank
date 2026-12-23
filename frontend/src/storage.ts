// Guardamos só IDs de contas de teste. Nenhum dado pessoal ou senha passa por aqui.
const ACCOUNT_KEY = 'nimbo.account';
const RECIPIENTS_KEY = 'nimbo.recipients';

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

export function savedRecipients(): string[] {
  try {
    const list: unknown = JSON.parse(read(RECIPIENTS_KEY) ?? '[]');
    return Array.isArray(list) ? list.filter((id): id is string => typeof id === 'string') : [];
  } catch {
    return [];
  }
}

export function saveRecipients(ids: string[]) {
  write(RECIPIENTS_KEY, JSON.stringify(ids));
}
