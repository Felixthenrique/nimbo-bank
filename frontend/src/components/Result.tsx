import type { ReactNode } from 'react';
import type { ApiError } from '../api';
import { formatBRL } from '../money';
import { Mascot } from './Cloud';

export type ExitTo = 'home' | 'statement';

export interface DetailRow {
  label: string;
  value: ReactNode;
  mono?: boolean;
}

/** Tela de operação concluída, com os dados devolvidos pela API. */
export function SuccessScreen({
  title,
  amountCents,
  rows,
  onExit,
}: {
  title: string;
  amountCents: number;
  rows: DetailRow[];
  onExit: (to: ExitTo) => void;
}) {
  return (
    <main className="screen result">
      <Mascot mood="happy" size={104} />
      <h1 className="result__title result__title--ok">{title}</h1>
      <strong className="result__amount">{formatBRL(amountCents)}</strong>
      <dl className="details card">
        {rows.map((row) => (
          <div key={row.label}>
            <dt>{row.label}</dt>
            <dd className={row.mono ? 'mono small' : undefined}>{row.value}</dd>
          </div>
        ))}
      </dl>
      <div className="stack result__actions">
        <button className="btn btn--primary" onClick={() => onExit('home')} autoFocus>
          Voltar ao início
        </button>
        <button className="btn btn--secondary" onClick={() => onExit('statement')}>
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
  onRetry,
  onExit,
}: {
  error: ApiError;
  message?: string;
  onRetry: () => void;
  onExit: (to: ExitTo) => void;
}) {
  const ownMissing = error.kind === 'not_found';
  const text = ownMissing
    ? 'Sua conta de teste não foi encontrada no servidor. Ele guarda os dados em memória e pode ter sido reiniciado.'
    : (message ?? error.message);

  return (
    <main className="screen result">
      <Mascot mood="sad" size={104} />
      <h1 className="result__title">
        {error.uncertain ? 'Não sabemos se a operação foi concluída' : 'Operação não concluída'}
      </h1>
      <p className="alert alert--error" role="alert">
        {text}
      </p>
      {error.uncertain && (
        <p className="hint center">
          A resposta não chegou, então o servidor pode ter processado o pedido. Confira o extrato antes de tentar de
          novo para não repetir a operação.
        </p>
      )}
      <div className="stack result__actions">
        {error.uncertain ? (
          <button className="btn btn--primary" onClick={() => onExit('statement')} autoFocus>
            Conferir extrato
          </button>
        ) : (
          !ownMissing && (
            <button className="btn btn--primary" onClick={onRetry} autoFocus>
              Revisar e tentar de novo
            </button>
          )
        )}
        <button className="btn btn--secondary" onClick={() => onExit('home')}>
          Voltar ao início
        </button>
      </div>
    </main>
  );
}
