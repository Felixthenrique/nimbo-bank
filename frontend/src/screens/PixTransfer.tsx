import { useRef, useState, type FormEvent } from 'react';
import {
  createDemoRecipient,
  lookupPixRecipient,
  sendPix,
  type ApiError,
  type PixRecipient,
  type Transaction,
} from '../api';
import { AmountField } from '../components/AmountField';
import { FailureScreen, SuccessScreen, type ExitTo } from '../components/Result';
import { Icon } from '../components/Icon';
import { KeyInput, confirmedType } from '../components/KeyInput';
import { checkAmount, formatAmount, formatBRL, parseBRL } from '../money';
import { formatDateTime } from '../format';
import { MAX_DESCRIPTION, formatPixKey, keyTypeLabel, parsePixKey, type PixKeyType } from '../pix';
import { savedContacts, saveContacts, type PixContact } from '../storage';
import { asApiError } from '../useStatement';

interface Props {
  accountId: string;
  balanceCents: number;
  onSettled: () => void;
  onExit: (to: ExitTo) => void;
}

type Step = 'key' | 'amount' | 'review' | 'done';
type Result = { tx: Transaction } | { error: ApiError };

/** Pix simulado: encontra o destinatário pela chave, confere os dados e só então envia. */
export function PixTransfer({ accountId, balanceCents, onSettled, onExit }: Props) {
  const [step, setStep] = useState<Step>('key');
  const [keyText, setKeyText] = useState('');
  const [chosenType, setChosenType] = useState<PixKeyType | null>(null);
  const [keyError, setKeyError] = useState<string | null>(null);
  const [looking, setLooking] = useState(false);
  const [recipient, setRecipient] = useState<PixRecipient | null>(null);
  const [amountText, setAmountText] = useState('');
  const [description, setDescription] = useState('');
  const [showErrors, setShowErrors] = useState(false);
  const [sending, setSending] = useState(false);
  const [result, setResult] = useState<Result | null>(null);
  const inFlight = useRef(false);
  const [contacts, setContacts] = useState(savedContacts);

  function updateContacts(next: PixContact[]) {
    saveContacts(next);
    setContacts(next);
  }

  const cents = parseBRL(amountText);
  const amountError =
    checkAmount(cents) ?? (cents! > balanceCents ? `Saldo insuficiente. Disponível: ${formatBRL(balanceCents)}.` : null);
  const note = description.trim();

  async function lookup(text: string, type?: PixKeyType, fromContact?: PixContact) {
    const parsed = parsePixKey(text, type);
    if (!parsed.ok) {
      setKeyError(parsed.message);
      return;
    }
    setLooking(true);
    setKeyError(null);
    try {
      setRecipient(await lookupPixRecipient(accountId, parsed.value, parsed.type));
      setStep('amount');
    } catch (e) {
      const error = asApiError(e);
      if (error.kind === 'self_transfer') setKeyError('Essa chave é da sua própria conta.');
      else setKeyError(error.message);
      // O servidor guarda tudo em memória: após reiniciar, o destinatário salvo deixa de existir.
      if (fromContact && error.kind === 'pix_key_not_found') {
        updateContacts(contacts.filter((c) => c.key !== fromContact.key));
        setKeyError('Esse destinatário de exemplo não existe mais no servidor e foi removido da lista.');
      }
    } finally {
      setLooking(false);
    }
  }

  function submitKey(event: FormEvent) {
    event.preventDefault();
    void lookup(keyText, confirmedType(keyText, chosenType));
  }

  function pickContact(contact: PixContact) {
    setKeyText(contact.key);
    setChosenType(contact.keyType);
    void lookup(contact.key, contact.keyType, contact);
  }

  function toReview(event: FormEvent) {
    event.preventDefault();
    setShowErrors(true);
    if (amountError || note.length > MAX_DESCRIPTION) return;
    setAmountText(formatAmount(cents!));
    setStep('review');
  }

  async function confirm() {
    if (inFlight.current || cents === null || !recipient) return;
    inFlight.current = true;
    setSending(true);
    try {
      // O keyId amarra a confirmação ao registro consultado; se a chave mudou, o servidor recusa.
      const tx = await sendPix(accountId, {
        key: recipient.key,
        keyType: recipient.keyType,
        keyId: recipient.keyId,
        amountCents: cents,
        description: note || undefined,
      });
      setResult({ tx });
    } catch (e) {
      setResult({ error: asApiError(e) });
    } finally {
      setSending(false);
      setStep('done');
      onSettled();
    }
  }

  function retry() {
    inFlight.current = false;
    const kind = result && 'error' in result ? result.error.kind : null;
    const lostKey = kind === 'pix_key_not_found' || kind === 'pix_key_changed';
    setResult(null);
    // Chave sumiu ou mudou de registro: descarta o destinatário antigo e volta à busca,
    // mantendo a chave digitada, o valor e a descrição.
    if (lostKey) setRecipient(null);
    setStep(lostKey ? 'key' : 'amount');
  }

  if (step === 'done' && result) {
    if ('error' in result) {
      const message =
        result.error.kind === 'pix_key_not_found'
          ? 'A chave deixou de existir antes da confirmação. Nada foi enviado. Busque o destinatário de novo.'
          : undefined;
      return <FailureScreen error={result.error} message={message} onRetry={retry} onExit={onExit} />;
    }
    const tx = result.tx;
    return (
      <SuccessScreen
        title="Pix enviado"
        amountCents={tx.amountCents}
        onExit={onExit}
        rows={[
          { label: 'Para', value: tx.counterpartyName ?? recipient?.holderName },
          ...(tx.pixKey && tx.pixKeyType
            ? [{ label: keyTypeLabel[tx.pixKeyType], value: formatPixKey(tx.pixKeyType, tx.pixKey) }]
            : []),
          ...(tx.description ? [{ label: 'Descrição', value: tx.description }] : []),
          { label: 'Novo saldo', value: formatBRL(tx.balanceAfterCents) },
          { label: 'Data', value: formatDateTime(tx.timestamp) },
          { label: 'Comprovante', value: tx.transactionId, mono: true },
        ]}
      />
    );
  }

  const back = () => {
    if (step === 'review') setStep('amount');
    else if (step === 'amount') setStep('key');
    else onExit('home');
  };
  const title = step === 'review' ? 'Revise antes de confirmar' : 'Pix';

  return (
    <main className="screen">
      <header className="topbar">
        <button className="icon-btn" onClick={back} disabled={sending} aria-label="Voltar">
          <Icon name="back" />
        </button>
        <h1 className="topbar__title">{title}</h1>
        <span className="icon-btn" aria-hidden="true" />
      </header>

      {step === 'key' && (
        <>
          <form className="stack" onSubmit={submitKey} noValidate>
            <p className="muted">
              Saldo disponível: <strong>{formatBRL(balanceCents)}</strong>
            </p>
            <KeyInput
              label="Chave Pix do destinatário"
              value={keyText}
              onChange={(value) => {
                setKeyText(value);
                setKeyError(null);
              }}
              chosenType={chosenType}
              onChooseType={setChosenType}
              error={keyError}
            />
            <button className="btn btn--primary" type="submit" disabled={looking}>
              {looking ? 'Buscando…' : 'Buscar destinatário'}
            </button>
          </form>
          <DemoContacts
            contacts={contacts}
            onCreated={(contact) => {
              updateContacts([...contacts, contact]);
              pickContact(contact);
            }}
            onPick={pickContact}
            disabled={looking}
          />
          <p className="hint center">Simulação: nomes e chaves são fictícios e nada é enviado a bancos reais.</p>
        </>
      )}

      {step === 'amount' && recipient && (
        <form className="stack" onSubmit={toReview} noValidate>
          <RecipientCard recipient={recipient} onChange={() => setStep('key')} />
          <p className="muted">
            Saldo disponível: <strong>{formatBRL(balanceCents)}</strong>
          </p>
          <AmountField value={amountText} onChange={setAmountText} error={showErrors ? amountError : null} />
          <div className="field">
            <label className="field__label" htmlFor="pix-description">
              Descrição (opcional)
            </label>
            <input
              id="pix-description"
              className={`input ${showErrors && note.length > MAX_DESCRIPTION ? 'is-invalid' : ''}`}
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              maxLength={MAX_DESCRIPTION}
              placeholder="Ex.: almoço de sexta"
              autoComplete="off"
              aria-describedby="pix-description-count"
            />
            <span id="pix-description-count" className="hint">
              {note.length}/{MAX_DESCRIPTION}
            </span>
          </div>
          <button className="btn btn--primary" type="submit">
            Continuar
          </button>
        </form>
      )}

      {step === 'review' && recipient && (
        <section className="stack">
          <div className="card review">
            <span className="muted">Pix</span>
            <strong className="review__amount">{formatBRL(cents!)}</strong>
            <dl className="details">
              <div>
                <dt>Para</dt>
                <dd>{recipient.holderName}</dd>
              </div>
              <div>
                <dt>{keyTypeLabel[recipient.keyType]}</dt>
                <dd className="mono">{formatPixKey(recipient.keyType, recipient.key)}</dd>
              </div>
              {note && (
                <div>
                  <dt>Descrição</dt>
                  <dd>{note}</dd>
                </div>
              )}
              <div>
                <dt>Saldo após a operação</dt>
                <dd>{formatBRL(balanceCents - cents!)}</dd>
              </div>
            </dl>
          </div>
          <p className="hint">
            Confira os dados. Depois de confirmado, o Pix simulado não pode ser desfeito.
          </p>
          <button className="btn btn--primary" onClick={confirm} disabled={sending} aria-busy={sending}>
            {sending ? <span className="spinner" aria-hidden="true" /> : null}
            {sending ? 'Enviando…' : 'Confirmar Pix'}
          </button>
          <button className="btn btn--ghost" onClick={() => setStep('amount')} disabled={sending}>
            Editar
          </button>
        </section>
      )}
    </main>
  );
}

function RecipientCard({ recipient, onChange }: { recipient: PixRecipient; onChange: () => void }) {
  return (
    <div className="recipient is-selected">
      <span className="recipient__avatar">{recipient.holderName.charAt(0)}</span>
      <span className="recipient__main">
        <span>{recipient.holderName}</span>
        <span className="small muted">
          {keyTypeLabel[recipient.keyType]} · {formatPixKey(recipient.keyType, recipient.key)}
        </span>
      </span>
      <button type="button" className="btn btn--text" onClick={onChange}>
        Trocar
      </button>
    </div>
  );
}

/** Destinatários de exemplo criados no servidor e lembrados neste navegador. */
function DemoContacts({
  contacts,
  onCreated,
  onPick,
  disabled,
}: {
  contacts: PixContact[];
  onCreated: (contact: PixContact) => void;
  onPick: (contact: PixContact) => void;
  disabled: boolean;
}) {
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function create() {
    if (creating) return;
    setCreating(true);
    setError(null);
    try {
      const demo = await createDemoRecipient();
      const email = demo.keys.find((k) => k.type === 'EMAIL') ?? demo.keys[0];
      onCreated({ name: demo.holderName, keyType: email.type, key: email.value });
    } catch (e) {
      setError(asApiError(e).message);
    } finally {
      setCreating(false);
    }
  }

  return (
    <div className="recipients">
      <span className="field__label">Destinatários de exemplo</span>
      {contacts.length === 0 && (
        <p className="hint">Crie um destinatário fictício, com nome e chave de teste, para experimentar o Pix.</p>
      )}
      <ul>
        {contacts.map((c) => (
          <li key={c.key}>
            <button type="button" className="recipient" onClick={() => onPick(c)} disabled={disabled}>
              <span className="recipient__avatar">{c.name.charAt(0)}</span>
              <span className="recipient__main">
                <span>{c.name}</span>
                <span className="small muted">
                  {keyTypeLabel[c.keyType]} · {formatPixKey(c.keyType, c.key)}
                </span>
              </span>
            </button>
          </li>
        ))}
      </ul>
      {error && <p className="field__error">{error}</p>}
      <button type="button" className="btn btn--secondary btn--small" onClick={create} disabled={creating}>
        <Icon name="plus" size={18} />
        {creating ? 'Criando…' : 'Criar destinatário de exemplo'}
      </button>
    </div>
  );
}
