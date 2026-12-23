import { useRef, useState, type FormEvent } from 'react';
import { deposit, type ApiError, type Transaction } from '../api';
import { AmountField } from '../components/AmountField';
import { FailureScreen, SuccessScreen, ProcessingScreen, finishProcessing, type ExitTo } from '../components/Result';
import { Icon } from '../components/Icon';
import { MAX_CENTS, checkAmount, formatAmount, formatBRL, parseBRL } from '../money';
import { formatDateTime } from '../format';
import { asApiError } from '../useStatement';

interface Props {
  accountId: string;
  balanceCents: number;
  onSettled: () => void;
  onExit: (to: ExitTo) => void;
}

type Result = { tx: Transaction } | { error: ApiError };

/**
 * Crédito de teste: adiciona saldo fictício à conta para experimentar o simulador.
 * Não representa um depósito bancário real nem passa por nenhuma integração externa.
 */
export function Deposit({ accountId, balanceCents, onSettled, onExit }: Props) {
  const [step, setStep] = useState<'form' | 'review' | 'done'>('form');
  const [amountText, setAmountText] = useState('');
  const [showErrors, setShowErrors] = useState(false);
  const [sending, setSending] = useState(false);
  const [result, setResult] = useState<Result | null>(null);
  // O ref bloqueia um segundo envio mesmo antes de o React redesenhar o botão desabilitado.
  const inFlight = useRef(false);

  const cents = parseBRL(amountText);
  const amountError =
    checkAmount(cents) ??
    (cents! > MAX_CENTS - balanceCents ? `Esse crédito passaria do saldo máximo de ${formatBRL(MAX_CENTS)}.` : null);

  function next(event: FormEvent) {
    event.preventDefault();
    setShowErrors(true);
    if (amountError) return;
    setAmountText(formatAmount(cents!));
    setStep('review');
  }

  async function confirm() {
    if (inFlight.current || cents === null) return;
    inFlight.current = true;
    setSending(true);
    const startedAt = performance.now();
    try {
      setResult({ tx: await deposit(accountId, cents) });
    } catch (e) {
      setResult({ error: asApiError(e) });
    } finally {
      await finishProcessing(startedAt);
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

  if (sending) return <ProcessingScreen title="Processando crédito de teste" />;

  if (step === 'done' && result) {
    return 'tx' in result ? (
      <SuccessScreen
        title="Crédito de teste concluído"
        amountCents={result.tx.amountCents}
        onExit={onExit}
        rows={[
          { label: 'Tipo', value: 'Crédito fictício' },
          { label: 'Novo saldo', value: formatBRL(result.tx.balanceAfterCents) },
          { label: 'Data', value: formatDateTime(result.tx.timestamp) },
          { label: 'Comprovante', value: result.tx.transactionId, mono: true },
        ]}
      />
    ) : (
      <FailureScreen error={result.error} onRetry={retry} onExit={onExit} />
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
        <h1 className="topbar__title">{step === 'review' ? 'Revise antes de confirmar' : 'Crédito de teste'}</h1>
        <span className="icon-btn" aria-hidden="true" />
      </header>

      {step === 'form' ? (
        <form className="stack" onSubmit={next} noValidate>
          <p className="alert alert--info">
            Crédito fictício para testar o simulador. Nenhum dinheiro real entra na conta e não há integração com
            bancos.
          </p>
          <p className="muted">
            Saldo disponível: <strong>{formatBRL(balanceCents)}</strong>
          </p>
          <AmountField value={amountText} onChange={setAmountText} error={showErrors ? amountError : null} />
          <button className="btn btn--primary" type="submit">
            Continuar
          </button>
        </form>
      ) : (
        <section className="stack">
          <div className="card review">
            <span className="muted">Crédito de teste</span>
            <strong className="review__amount">{formatBRL(cents!)}</strong>
            <dl className="details">
              <div>
                <dt>Tipo</dt>
                <dd>Crédito fictício</dd>
              </div>
              <div>
                <dt>Saldo após a operação</dt>
                <dd>{formatBRL(balanceCents + cents!)}</dd>
              </div>
            </dl>
          </div>
          <p className="hint">Valor simulado, sem dinheiro real. Depois de confirmado, o lançamento fica no extrato.</p>
          <button className="btn btn--primary" onClick={confirm} disabled={sending} aria-busy={sending}>
            {sending ? <span className="spinner" aria-hidden="true" /> : null}
            {sending ? 'Enviando…' : 'Confirmar crédito de teste'}
          </button>
          <button className="btn btn--ghost" onClick={() => setStep('form')} disabled={sending}>
            Editar
          </button>
        </section>
      )}
    </main>
  );
}
