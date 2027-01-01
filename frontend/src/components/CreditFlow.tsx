import { useEffect, useRef, useState, type ReactNode } from "react";
import {
  acknowledgeCreditPending,
  authorizeRecentPurchase,
  hasPendingCredit,
  type MovementOperation,
} from "../api";
import { asApiError } from "../useStatement";
import { ConfirmMovement } from "./ConfirmMovement";
import { Mascot } from "./Cloud";
import { TopBar } from "./TopBar";

export interface CreditAction {
  title: string;
  summary: ReactNode;
  operation: MovementOperation;
  label: string;
  run: (token: string) => Promise<void>;
}

export function CreditConfirmation({
  accountId,
  action,
  onCancel,
  onDone,
}: {
  accountId: string;
  action: CreditAction;
  onCancel: () => void;
  onDone: () => void;
}) {
  const [busy, setBusy] = useState(false);
  const [checkingRecent, setCheckingRecent] = useState(
    action.operation.type === "CARD_PURCHASE" && !!action.operation.toAccountId,
  );
  const recentAttempted = useRef(false);
  const [failure, setFailure] = useState<{
    message: string;
    uncertain: boolean;
  } | null>(null);
  const running = useRef(false);
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);
  async function run(token: string) {
    if (running.current) return;
    running.current = true;
    setBusy(true);
    setFailure(null);
    try {
      await action.run(token);
      if (alive.current) onDone();
    } catch (e) {
      const err = asApiError(e);
      if (alive.current)
        setFailure({ message: err.message, uncertain: err.uncertain });
    } finally {
      running.current = false;
      if (alive.current) setBusy(false);
    }
  }
  useEffect(() => {
    if (
      !checkingRecent ||
      recentAttempted.current ||
      action.operation.type !== "CARD_PURCHASE" ||
      !action.operation.toAccountId
    )
      return;
    recentAttempted.current = true;
    void authorizeRecentPurchase(accountId, action.operation)
      .then(({ token }) => {
        if (alive.current) return run(token);
      })
      .catch(() => {
        // No movement has been sent; safely fall back to the explicit PIN flow.
      })
      .finally(() => {
        if (alive.current) setCheckingRecent(false);
      });
  }, [accountId, action, checkingRecent]);
  return (
    <main className="screen credit-screen">
      <TopBar
        title={action.title}
        onBack={onCancel}
        disabled={busy || checkingRecent}
      />
      {busy || checkingRecent ? (
        <div className="empty credit-loading" role="status">
          <Mascot mood="busy" size={96} />
          <p>Confirmando sua operação…</p>
        </div>
      ) : (
        <>
          {failure && (
            <div className="alert alert--error" role="alert">
              <strong>
                {failure.uncertain
                  ? "Resultado ainda não confirmado"
                  : "Operação não concluída"}
              </strong>
              <p>
                {failure.uncertain
                  ? "Confira o resultado. Se preferir confirmar novamente aqui, a mesma operação será recuperada sem uma nova cobrança."
                  : failure.message}
              </p>
            </div>
          )}
          <ConfirmMovement
            accountId={accountId}
            operation={action.operation}
            summary={action.summary}
            actionLabel={failure ? "Confirmar novamente" : action.label}
            onAuthorized={(token) => void run(token)}
          />
          <button
            type="button"
            className="btn btn--secondary"
            onClick={onCancel}
          >
            Voltar sem confirmar
          </button>
        </>
      )}
    </main>
  );
}

export function useCreditResource<T>(load: () => Promise<T>) {
  const [data, setData] = useState<T | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const request = useRef(0);
  const query = useRef(load);
  query.current = load;
  async function reload(): Promise<boolean> {
    const id = ++request.current;
    setLoading(true);
    setError("");
    try {
      const result = await query.current();
      if (id !== request.current) return false;
      setData(result);
      return true;
    } catch (e) {
      if (id === request.current) setError(asApiError(e).message);
      return false;
    } finally {
      if (id === request.current) setLoading(false);
    }
  }
  useEffect(() => {
    void reload();
    return () => {
      request.current++;
    };
  }, []);
  return { data, loading, error, reload };
}

export function CreditLoadState({
  loading,
  error,
  onRetry,
}: {
  loading: boolean;
  error: string;
  onRetry: () => void;
}) {
  if (error)
    return (
      <div className="card stack">
        <p role="alert" className="alert alert--error">
          {error}
        </p>
        <button className="btn btn--secondary" onClick={onRetry}>
          Tentar novamente
        </button>
      </div>
    );
  if (loading)
    return (
      <div className="empty credit-loading" role="status">
        <Mascot mood="busy" size={86} />
        <p>Carregando…</p>
      </div>
    );
  return null;
}

export function CreditSummary({
  title,
  value,
  detail,
}: {
  title: string;
  value?: string;
  detail?: string;
}) {
  return (
    <section className="card stack">
      <h2>{title}</h2>
      {value && <strong className="credit-value">{value}</strong>}
      {detail && <p className="muted">{detail}</p>}
    </section>
  );
}

export const creditDate = (value: string) => {
  const [year, month, day] = value.slice(0, 10).split("-");
  return day ? day + "/" + month + "/" + year : month + "/" + year;
};
export const creditMonth = (value: string) =>
  new Intl.DateTimeFormat("pt-BR", {
    month: "long",
    year: "numeric",
    timeZone: "UTC",
  }).format(new Date(value + "-01T12:00:00Z"));
export const creditRate = (bps: number) =>
  (bps / 100).toLocaleString("pt-BR", { maximumFractionDigits: 2 }) +
  "% ao mês";

export function PendingCreditNotice({
  accountId,
  onRefresh,
}: {
  accountId: string;
  onRefresh: () => Promise<boolean>;
}) {
  const [status, setStatus] = useState<"idle" | "loading" | "ready" | "failed">(
    "idle",
  );
  const refreshing = useRef(false);
  if (!hasPendingCredit(accountId)) return null;

  async function refresh() {
    if (refreshing.current) return;
    refreshing.current = true;
    setStatus("loading");
    try {
      // A failed or obsolete refresh must not unlock a new credit operation.
      setStatus((await onRefresh()) ? "ready" : "failed");
    } catch {
      setStatus("failed");
    } finally {
      refreshing.current = false;
    }
  }

  return (
    <section className="card stack" role="status">
      <h2>Operação com resultado pendente</h2>
      <p className="muted">
        Confira suas faturas, limite e empréstimos antes de começar outra
        operação. Repetir exatamente a mesma operação usa o identificador
        anterior.
      </p>
      {status === "failed" && (
        <p className="alert alert--error" role="alert">
          Não foi possível atualizar os dados de crédito. Tente novamente antes
          de continuar.
        </p>
      )}
      {status !== "ready" ? (
        <button
          className="btn btn--secondary"
          disabled={status === "loading"}
          onClick={() => void refresh()}
        >
          {status === "loading" ? "Atualizando…" : "Atualizar e conferir"}
        </button>
      ) : (
        <>
          <p className="hint">
            Continue apenas depois de verificar se a operação já ocorreu. Não há
            uma nova cobrança automática.
          </p>
          <button
            className="btn btn--secondary"
            onClick={() => {
              acknowledgeCreditPending(accountId);
              setStatus("idle");
            }}
          >
            Já conferi, continuar
          </button>
        </>
      )}
    </section>
  );
}
