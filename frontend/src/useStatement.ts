import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError, getStatementPage, type Statement } from "./api";

export function asApiError(e: unknown): ApiError {
  return e instanceof ApiError
    ? e
    : new ApiError("server", "Algo deu errado. Tente de novo.");
}

/** Extrato da conta, que também é a fonte do saldo exibido. */
export function useStatement(accountId: string | null) {
  const [statement, setStatement] = useState<Statement | null>(null);
  const [error, setError] = useState<ApiError | null>(null);
  const [loading, setLoading] = useState(false);
  const [updatedAt, setUpdatedAt] = useState<Date | null>(null);
  // Só a resposta mais recente vale; uma consulta lenta não sobrescreve uma mais nova.
  const latest = useRef(0);

  const refresh = useCallback(async () => {
    if (!accountId) return;
    const call = ++latest.current;
    setLoading(true);
    try {
      const result = await getStatementPage(accountId, { limit: 4 });
      if (call !== latest.current) return;
      setStatement(result);
      setError(null);
      setUpdatedAt(new Date());
    } catch (e) {
      if (call === latest.current) setError(asApiError(e));
    } finally {
      if (call === latest.current) setLoading(false);
    }
  }, [accountId]);

  useEffect(() => {
    // Conta trocada ou sessão encerrada: descarta qualquer resposta ainda a caminho da conta anterior.
    latest.current++;
    setStatement(null);
    setError(null);
    void refresh();
  }, [refresh]);

  return { statement, error, loading, updatedAt, refresh };
}
