// Índice local para recuperar Pix após fechar a página. Não guarda valor, chave Pix,
// destinatário, descrição, PIN nem autorização: só identificadores e data da tentativa.
export interface PendingPix {
  id: string;
  createdAt: string;
  fingerprintKey: string;
}

const prefix = (accountId: string) => `nimbo.pendingPix.${accountId}.`;
const localKey = (accountId: string, id: string) => prefix(accountId) + id;
const memory = new Map<string, PendingPix>();
const UUID = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const FINGERPRINT = /^nimbo\.pendingMovement\.[0-9a-f]{64}$/;

function valid(data: unknown, id: string): data is PendingPix {
  if (!data || typeof data !== "object") return false;
  const p = data as PendingPix;
  return (
    p.id === id &&
    UUID.test(id) &&
    typeof p.createdAt === "string" &&
    Number.isFinite(Date.parse(p.createdAt)) &&
    typeof p.fingerprintKey === "string" &&
    FINGERPRINT.test(p.fingerprintKey)
  );
}

export function pendingPixRecord(
  accountId: string,
  id: string,
): PendingPix | undefined {
  const key = localKey(accountId, id);
  if (typeof window !== "undefined") {
    try {
      const saved: unknown = JSON.parse(localStorage.getItem(key) ?? "null");
      if (valid(saved, id) && localStorage.getItem(saved.fingerprintKey) === id)
        return saved;
      return undefined;
    } catch {
      return undefined;
    }
  }
  return memory.get(key);
}

export function rememberPendingPix(
  accountId: string,
  id: string,
  fingerprintKey: string,
) {
  const record = pendingPixRecord(accountId, id) ?? {
    id,
    fingerprintKey,
    createdAt: new Date().toISOString(),
  };
  const key = localKey(accountId, id);
  if (typeof window !== "undefined")
    localStorage.setItem(key, JSON.stringify(record));
  memory.set(key, record);
}

export function forgetPendingPix(accountId: string, id: string) {
  const key = localKey(accountId, id);
  memory.delete(key);
  if (typeof window !== "undefined") localStorage.removeItem(key);
}

export function listPendingPix(accountId: string): PendingPix[] {
  const start = prefix(accountId);
  const entries: PendingPix[] = [];
  if (typeof window !== "undefined") {
    try {
      for (let i = 0; i < localStorage.length; i++) {
        const key = localStorage.key(i);
        if (!key?.startsWith(start)) continue;
        const record = pendingPixRecord(accountId, key.slice(start.length));
        if (record) entries.push(record);
      }
    } catch {
      return [];
    }
  } else {
    for (const [key, record] of memory)
      if (key.startsWith(start)) entries.push(record);
  }
  return entries.sort((a, b) => b.createdAt.localeCompare(a.createdAt));
}
