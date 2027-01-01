import { useState, type ReactNode } from "react";
import type { Transaction } from "../api";
import { TransactionReceipt } from "./TransactionReceipt";
import type { ApiError } from "../api";
import { formatBRL } from "../money";
import { Mascot } from "./Cloud";

export type ExitTo = "home" | "statement";

export interface DetailRow {
  label: string;
  value: ReactNode;
  mono?: boolean;
}

// A animação tem uma duração mínima, mas nunca decide o resultado da operação.
const MIN_PROCESSING_MS = 3_000;
export async function finishProcessing(startedAt: number) {
  const remaining = MIN_PROCESSING_MS - (performance.now() - startedAt);
  if (remaining > 0)
    await new Promise<void>((resolve) => setTimeout(resolve, remaining));
}

export function ProcessingScreen({ title }: { title: string }) {
  return (
    <main
      className="screen result processing-screen"
      aria-busy="true"
      role="status"
    >
      <Mascot mood="calm" size={148} />
      <h1 className="result__title">{title}</h1>
      <p className="muted">Aguarde a confirmação da operação.</p>
      <span className="processing-dots" aria-hidden="true">
        <i />
        <i />
        <i />
      </span>
    </main>
  );
}

/** Tela de operação concluída, com os dados devolvidos pela API. */
export function SuccessScreen({
  title,
  amountCents,
  rows,
  transaction,
  onExit,
}: {
  title: string;
  amountCents: number;
  rows: DetailRow[];
  transaction?: Transaction;
  onExit: (to: ExitTo) => void;
}) {
  const [receipt, setReceipt] = useState(false);
  if (receipt && transaction)
    return (
      <TransactionReceipt
        transaction={transaction}
        onBack={() => setReceipt(false)}
      />
    );
  return (
    <main className="screen result result--success">
      <Mascot mood="happy" size={156} />
      <h1 className="result__title result__title--ok">{title}</h1>
      <strong className="result__amount">{formatBRL(amountCents)}</strong>
      <dl className="details card">
        {rows
          .filter((row) => row.label !== "Comprovante" || !transaction)
          .map((row) => (
            <div key={row.label}>
              <dt>{row.label}</dt>
              <dd className={row.mono ? "mono small" : undefined}>
                {row.value}
              </dd>
            </div>
          ))}
      </dl>
      <div className="stack result__actions">
        {transaction && (
          <button
            className="btn btn--primary"
            onClick={() => setReceipt(true)}
            autoFocus
          >
            Ver comprovante
          </button>
        )}
        <button
          className={transaction ? "btn btn--secondary" : "btn btn--primary"}
          onClick={() => onExit("home")}
          autoFocus={!transaction}
        >
          Voltar ao início
        </button>
        <button className="btn btn--text" onClick={() => onExit("statement")}>
          Ver extrato
        </button>
      </div>
    </main>
  );
}

/** Tela de falha. Se a resposta não chegou, orienta a conferir o extrato em vez de repetir. */
export function FailureScreen({
  error,
  message,
  onCheck,
  checking = false,
  checkMessage,
  onRetry,
  onExit,
}: {
  error: ApiError;
  message?: string;
  onCheck?: () => void;
  checking?: boolean;
  checkMessage?: string;
  onRetry: () => void;
  onExit: (to: ExitTo) => void;
}) {
  const ownMissing = error.kind === "not_found";
  const text = ownMissing
    ? "Sua conta de teste não foi encontrada no servidor."
    : (message ?? error.message);

  return (
    <main className="screen result result--failure">
      <Mascot mood="sad" size={156} />
      <h1 className="result__title">
        {error.uncertain
          ? "Não sabemos se a operação foi concluída"
          : "Operação não concluída"}
      </h1>
      <p className="alert alert--error" role="alert">
        {text}
      </p>
      {error.uncertain && (
        <p className="hint center">
          A resposta não chegou. Você pode consultar o extrato ou tentar
          novamente com a mesma identificação, sem duplicar a operação.
        </p>
      )}
      {checkMessage && (
        <p className="alert alert--info" role="status">
          {checkMessage}
        </p>
      )}
      <div className="stack result__actions">
        {error.uncertain ? (
          <>
            {onCheck && (
              <button
                className="btn btn--primary"
                onClick={onCheck}
                disabled={checking}
                autoFocus
              >
                {checking ? "Consultando…" : "Consultar situação"}
              </button>
            )}
            <button
              className={onCheck ? "btn btn--secondary" : "btn btn--primary"}
              onClick={() => onExit("statement")}
              disabled={checking}
              autoFocus={!onCheck}
            >
              Conferir extrato
            </button>
            {error.code !== "IDEMPOTENCY_CONFLICT" && (
              <button
                className="btn btn--secondary"
                onClick={onRetry}
                disabled={checking}
              >
                Tentar novamente com segurança
              </button>
            )}
          </>
        ) : (
          !ownMissing && (
            <button className="btn btn--primary" onClick={onRetry} autoFocus>
              Revisar e tentar de novo
            </button>
          )
        )}
        <button
          className="btn btn--secondary"
          onClick={() => onExit("home")}
          disabled={checking}
        >
          Voltar ao início
        </button>
      </div>
    </main>
  );
}
