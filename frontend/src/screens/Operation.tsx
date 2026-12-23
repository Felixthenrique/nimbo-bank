import { useEffect, useRef, useState, type FormEvent } from 'react';
import { createAccount, deposit, getBalance, isUuid, transfer, withdraw, type ApiError, type Transaction } from '../api';
import { Mascot } from '../components/Cloud';
import { Icon } from '../components/Icon';
import { MAX_CENTS, checkAmount, formatAmount, formatBRL, parseBRL } from '../money';
import { formatDateTime, shortId } from '../format';
import { savedRecipients, saveRecipients } from '../storage';
import { asApiError } from '../useStatement';

export type OpKind = 'deposit' | 'withdraw' | 'transfer';

const copy: Record<OpKind, { title: string; confirm: string; done: string; debit: boolean }> = {
  deposit: { title: 'Depositar', confirm: 'Confirmar depósito', done: 'Depósito concluído', debit: false },
  withdraw: { title: 'Sacar', confirm: 'Confirmar saque', done: 'Saque concluído', debit: true },
  transfer: { title: 'Transferir', confirm: 'Confirmar transferência', done: 'Transferência concluída', debit: true },
};

const QUICK_AMOUNTS = [2000, 5000, 10000];

interface Props {
  kind: OpKind;
  accountId: string;
  balanceCents: number;
  onSettled: () => void;
  onExit: (to: 'home' | 'statement') => void;
}

type Result = { tx: Transaction } | { error: ApiError };

export function Operation({ kind, accountId, balanceCents, onSettled, onExit }: Props) {
  const c = copy[kind];
  const [step, setStep] = useState<'form' | 'review' | 'done'>('form');
  const [amountText, setAmountText] = useState('');
  const [recipient, setRecipient] = useState('');
  const [showErrors, setShowErrors] = useState(false);
  const [sending, setSending] = useState(false);
  const [result, setResult] = useState<Result | null>(null);
  // O ref bloqueia um segundo envio mesmo antes de o React redesenhar o botão desabilitado.
  const inFlight = useRef(false);

  const cents = parseBRL(amountText);
  const toId = recipient.trim().toLowerCase();
  const errors = validate();

  function validate() {
    const amount =
      checkAmount(cents) ??
      (c.debit && cents! > balanceCents
        ? `Saldo insuficiente. Disponível: ${formatBRL(balanceCents)}.`
        : !c.debit && cents! > MAX_CENTS - balanceCents
          ? `Esse depósito passaria do saldo máximo de ${formatBRL(MAX_CENTS)}.`
          : null);
    let to: string | null = null;
    if (kind === 'transfer') {
      if (!toId) to = 'Informe o ID da conta de destino.';
      else if (!isUuid(toId)) to = 'ID inválido. Use o formato UUID ou escolha um destinatário de teste.';
      else if (toId === accountId) to = 'Esse é o ID da sua própria conta.';
    }
    return { amount, to };
  }

  function next(event: FormEvent) {
    event.preventDefault();
    setShowErrors(true);
    if (errors.amount || errors.to) return;
    setAmountText(formatAmount(cents!));
    setStep('review');
  }

  async function confirm() {
    if (inFlight.current || cents === null) return;
    inFlight.current = true;
    setSending(true);
    try {
      const tx =
        kind === 'deposit'
          ? await deposit(accountId, cents)
          : kind === 'withdraw'
            ? await withdraw(accountId, cents)
            : await transfer(accountId, toId, cents);
      setResult({ tx });
    } catch (e) {
      setResult({ error: asApiError(e) });
    } finally {
      setSending(false);
      setStep('done');
      // Mesmo após erro o saldo pode ter mudado (por exemplo, em outra aba).
      onSettled();
    }
  }

  function retry() {
    inFlight.current = false;
    setResult(null);
    setStep('form');
  }

  if (step === 'done' && result) {
    return 'tx' in result ? (
      <Success kind={kind} tx={result.tx} onExit={onExit} />
    ) : (
      <Failure error={result.error} onRetry={retry} onExit={onExit} />
    );
  }

  return (
    <main className="screen">
      <header className="topbar">
        <button
          className="icon-btn"
          onClick={() => (step === 'review' ? setStep('form') : onExit('home'))}
          disabled={sending}
          aria-label="Voltar"
        >
          <Icon name="back" />
        </button>
        <h1 className="topbar__title">{step === 'review' ? 'Revise antes de confirmar' : c.title}</h1>
        <span className="icon-btn" aria-hidden="true" />
      </header>

      {step === 'form' ? (
        <form className="stack" onSubmit={next} noValidate>
          <p className="muted">
            Saldo disponível: <strong>{formatBRL(balanceCents)}</strong>
          </p>

          <label className="field">
            <span className="field__label">Valor</span>
            <span className={`money-input ${showErrors && errors.amount ? 'is-invalid' : ''}`}>
              <span className="money-input__prefix">R$</span>
              <input
                value={amountText}
                onChange={(e) => setAmountText(e.target.value)}
                onBlur={() => cents !== null && setAmountText(formatAmount(cents))}
                inputMode="decimal"
                placeholder="0,00"
                autoComplete="off"
                autoFocus
                aria-invalid={showErrors && !!errors.amount}
                aria-describedby="amount-error"
              />
            </span>
            <span id="amount-error" className="field__error" role="alert">
              {showErrors && errors.amount}
            </span>
          </label>

          <div className="quick">
            {QUICK_AMOUNTS.map((v) => (
              <button key={v} type="button" className="chip chip--light" onClick={() => setAmountText(formatAmount(v))}>
                {formatBRL(v)}
              </button>
            ))}
          </div>

          {kind === 'transfer' && (
            <>
              <label className="field">
                <span className="field__label">ID da conta de destino</span>
                <input
                  className={`input input--mono ${showErrors && errors.to ? 'is-invalid' : ''}`}
                  value={recipient}
                  onChange={(e) => setRecipient(e.target.value)}
                  placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
                  autoComplete="off"
                  spellCheck={false}
                  aria-invalid={showErrors && !!errors.to}
                  aria-describedby="to-error"
                />
                <span id="to-error" className="field__error" role="alert">
                  {showErrors && errors.to}
                </span>
              </label>
              <Recipients ownId={accountId} selected={toId} onSelect={setRecipient} />
            </>
          )}

          <button className="btn btn--primary" type="submit">
            Continuar
          </button>
        </form>
      ) : (
        <section className="stack">
          <div className="card review">
            <span className="muted">{c.title}</span>
            <strong className="review__amount">{formatBRL(cents!)}</strong>
            <dl className="details">
              <div>
                <dt>{kind === 'deposit' ? 'Na conta' : 'Da conta'}</dt>
                <dd className="mono">{shortId(accountId)}</dd>
              </div>
              {kind === 'transfer' && (
                <div>
                  <dt>Para a conta</dt>
                  <dd className="mono" title={toId}>
                    {shortId(toId)}
                  </dd>
                </div>
              )}
              <div>
                <dt>Saldo após a operação</dt>
                <dd>{formatBRL(c.debit ? balanceCents - cents! : balanceCents + cents!)}</dd>
              </div>
            </dl>
          </div>
          <p className="hint">Confira os dados. Depois de confirmada, a operação não pode ser desfeita.</p>
          <button className="btn btn--primary" onClick={confirm} disabled={sending} aria-busy={sending}>
            {sending ? <span className="spinner" aria-hidden="true" /> : null}
            {sending ? 'Enviando…' : c.confirm}
          </button>
          <button className="btn btn--ghost" onClick={() => setStep('form')} disabled={sending}>
            Editar
          </button>
        </section>
      )}
    </main>
  );
}

function Success({ kind, tx, onExit }: { kind: OpKind; tx: Transaction; onExit: Props['onExit'] }) {
  return (
    <main className="screen result">
      <Mascot mood="happy" size={104} />
      <h1 className="result__title result__title--ok">{copy[kind].done}</h1>
      <strong className="result__amount">{formatBRL(tx.amountCents)}</strong>
      <dl className="details card">
        {tx.counterpartyAccountId && (
          <div>
            <dt>Para a conta</dt>
            <dd className="mono">{shortId(tx.counterpartyAccountId)}</dd>
          </div>
        )}
        <div>
          <dt>Novo saldo</dt>
          <dd>{formatBRL(tx.balanceAfterCents)}</dd>
        </div>
        <div>
          <dt>Data</dt>
          <dd>{formatDateTime(tx.timestamp)}</dd>
        </div>
        <div>
          <dt>Comprovante</dt>
          <dd className="mono small">{tx.transactionId}</dd>
        </div>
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

function Failure({
  error,
  onRetry,
  onExit,
}: {
  error: ApiError;
  onRetry: () => void;
  onExit: Props['onExit'];
}) {
  const ownMissing = error.kind === 'not_found';
  const message = ownMissing
    ? 'Sua conta de teste não foi encontrada no servidor. Ele guarda os dados em memória e pode ter sido reiniciado.'
    : error.message;

  return (
    <main className="screen result">
      <Mascot mood="sad" size={104} />
      <h1 className="result__title">
        {error.uncertain ? 'Não sabemos se a operação foi concluída' : 'Operação não concluída'}
      </h1>
      <p className="alert alert--error" role="alert">
        {message}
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

/** Contas de destino criadas para teste, guardadas neste navegador. */
function Recipients({ ownId, selected, onSelect }: { ownId: string; selected: string; onSelect: (id: string) => void }) {
  const [ids, setIds] = useState(() => savedRecipients().filter((id) => id !== ownId));
  const [balances, setBalances] = useState<Record<string, number>>({});
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Consulta os saldos reais na API e descarta contas que o servidor já não conhece.
  useEffect(() => {
    let active = true;
    Promise.allSettled(ids.map((id) => getBalance(id))).then((results) => {
      if (!active) return;
      const found: Record<string, number> = {};
      const gone: string[] = [];
      results.forEach((r, i) => {
        if (r.status === 'fulfilled') found[ids[i]] = r.value;
        else if (asApiError(r.reason).kind === 'not_found') gone.push(ids[i]);
      });
      setBalances(found);
      if (gone.length) {
        const kept = ids.filter((id) => !gone.includes(id));
        saveRecipients(kept);
        setIds(kept);
      }
    });
    return () => {
      active = false;
    };
  }, [ids]);

  async function create() {
    if (creating) return;
    setCreating(true);
    setError(null);
    try {
      const id = await createAccount();
      const next = [...ids, id];
      saveRecipients(next);
      setIds(next);
      onSelect(id);
    } catch (e) {
      setError(asApiError(e).message);
    } finally {
      setCreating(false);
    }
  }

  return (
    <div className="recipients">
      <span className="field__label">Destinatários de teste</span>
      {ids.length === 0 && <p className="hint">Crie uma conta de destino para testar a transferência.</p>}
      <ul>
        {ids.map((id, i) => (
          <li key={id}>
            <button
              type="button"
              className={`recipient ${selected === id ? 'is-selected' : ''}`}
              onClick={() => onSelect(id)}
              aria-pressed={selected === id}
            >
              <span className="recipient__avatar">{i + 1}</span>
              <span className="recipient__main">
                <span>Destinatário de teste {i + 1}</span>
                <span className="mono small muted">{shortId(id)}</span>
              </span>
              <span className="small muted">{id in balances ? formatBRL(balances[id]) : '…'}</span>
            </button>
          </li>
        ))}
      </ul>
      {error && <p className="field__error">{error}</p>}
      <button type="button" className="btn btn--secondary btn--small" onClick={create} disabled={creating}>
        <Icon name="plus" size={18} />
        {creating ? 'Criando…' : 'Criar destinatário de teste'}
      </button>
    </div>
  );
}
