import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  createDemoRecipient,
  checkPendingPix,
  lookupPixRecipient,
  sendPix,
  type ApiError,
  type PixRecipient,
  type Transaction,
} from "../api";
import { AmountField } from "../components/AmountField";
import { ConfirmMovement } from "../components/ConfirmMovement";
import { Mascot } from "../components/Cloud";
import {
  FailureScreen,
  SuccessScreen,
  ProcessingScreen,
  finishProcessing,
  type ExitTo,
} from "../components/Result";
import { Icon } from "../components/Icon";
import { KeyInput, confirmedType } from "../components/KeyInput";
import { TopBar } from "../components/TopBar";
import { checkAmount, formatAmount, formatBRL, parseBRL } from "../money";
import { formatDateTime } from "../format";
import {
  MAX_DESCRIPTION,
  formatPixKey,
  keyTypeLabel,
  parsePixKey,
  type PixKeyType,
} from "../pix";
import type { PixCode } from "../pixCode";
import {
  balanceHidden,
  savedContacts,
  saveContacts,
  type PixContact,
} from "../storage";
import { asApiError } from "../useStatement";

interface Props {
  accountId: string;
  balanceCents: number;
  onSettled: () => void;
  onExit: (to: ExitTo) => void;
  // Volta para a tela de origem (área Pix, leitor). Sem ele, volta ao início.
  onBack?: () => void;
  // Ponto de partida: um destinatário de exemplo ou um código do Nimbo já validado.
  start?: { contact: PixContact } | { code: PixCode };
}

// O keyId do código não bate com o cadastro atual: a chave foi removida ou recadastrada.
const STALE_CODE =
  "Esse código não vale mais: a chave foi removida ou recadastrada depois que ele foi gerado. Nada foi enviado. Peça um novo código a quem vai receber.";

type Step = "key" | "amount" | "review" | "confirm" | "done";
type Result = { tx: Transaction } | { error: ApiError };

/** Pix simulado: encontra o destinatário pela chave, confere os dados e só então envia. */
export function PixTransfer({
  accountId,
  balanceCents,
  onSettled,
  onExit,
  onBack,
  start,
}: Props) {
  const code = start && "code" in start ? start.code : null;
  const hideBalance = balanceHidden();
  const [step, setStep] = useState<Step>("key");
  const [keyText, setKeyText] = useState("");
  const [chosenType, setChosenType] = useState<PixKeyType | null>(null);
  const [keyError, setKeyError] = useState<string | null>(null);
  const [looking, setLooking] = useState(false);
  const [recipient, setRecipient] = useState<PixRecipient | null>(null);
  const [amountText, setAmountText] = useState("");
  const [description, setDescription] = useState("");
  const [showErrors, setShowErrors] = useState(false);
  const [sending, setSending] = useState(false);
  const [result, setResult] = useState<Result | null>(null);
  const [checking, setChecking] = useState(false);
  const [checkMessage, setCheckMessage] = useState("");
  const inFlight = useRef(false);
  const [contacts, setContacts] = useState(() => savedContacts(accountId));
  const [codeError, setCodeError] = useState<string | null>(null);
  const started = useRef(false);

  function updateContacts(next: PixContact[]) {
    saveContacts(accountId, next);
    setContacts(next);
  }

  const cents = parseBRL(amountText);
  const amountError =
    checkAmount(cents) ??
    (cents! > balanceCents
      ? hideBalance
        ? "Saldo insuficiente."
        : `Saldo insuficiente. Disponível: ${formatBRL(balanceCents)}.`
      : null);
  const note = description.trim();

  async function lookup(
    text: string,
    type?: PixKeyType,
    fromContact?: PixContact,
  ) {
    const parsed = parsePixKey(text, type);
    if (!parsed.ok) {
      setKeyError(parsed.message);
      return;
    }
    setLooking(true);
    setKeyError(null);
    try {
      setRecipient(
        await lookupPixRecipient(accountId, parsed.value, parsed.type),
      );
      setStep("amount");
    } catch (e) {
      const error = asApiError(e);
      if (error.kind === "self_transfer")
        setKeyError("Essa chave é da sua própria conta.");
      else setKeyError(error.message);
      // Uma chave que deixou de existir no servidor deve sair dos contatos locais.
      if (fromContact && error.kind === "pix_key_not_found") {
        updateContacts(contacts.filter((c) => c.key !== fromContact.key));
        setKeyError(
          "Esse destinatário de exemplo não existe mais no servidor e foi removido da lista.",
        );
      }
    } finally {
      setLooking(false);
    }
  }

  // Com código, o destinatário vem da consulta atual na API e precisa ser o mesmo cadastro do código.
  async function lookupCode(code: PixCode) {
    setLooking(true);
    setCodeError(null);
    try {
      const found = await lookupPixRecipient(accountId, code.key, code.keyType);
      if (
        found.keyId !== code.keyId ||
        found.key !== code.key ||
        found.keyType !== code.keyType
      ) {
        setCodeError(STALE_CODE);
        return;
      }
      setRecipient(found);
      if (code.amountCents !== null)
        setAmountText(formatAmount(code.amountCents));
      setStep("amount");
    } catch (e) {
      const error = asApiError(e);
      if (error.kind === "self_transfer")
        setCodeError("Esse código é de uma chave da sua própria conta.");
      else if (error.kind === "pix_key_not_found") setCodeError(STALE_CODE);
      else setCodeError(error.message);
    } finally {
      setLooking(false);
    }
  }

  // O ponto de partida roda uma única vez, mesmo com o StrictMode montando duas vezes.
  useEffect(() => {
    if (started.current || !start) return;
    started.current = true;
    if ("code" in start) void lookupCode(start.code);
    else pickContact(start.contact);
  }, []);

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
    setStep("review");
  }

  // Exatamente os dados revisados; a autorização do PIN/aparelho vale só para eles.
  const pixData =
    recipient && cents !== null
      ? {
          key: recipient.key,
          keyType: recipient.keyType,
          keyId: recipient.keyId,
          amountCents: cents,
          description: note || undefined,
        }
      : null;

  // Chamado uma vez por token, depois da confirmação explícita na tela do PIN.
  async function send(token: string) {
    if (inFlight.current || !pixData) return;
    inFlight.current = true;
    setSending(true);
    setCheckMessage("");
    const startedAt = performance.now();
    try {
      // O keyId amarra o envio ao registro consultado; se a chave mudou, o servidor recusa.
      const tx = await sendPix(accountId, pixData, token);
      setResult({ tx });
    } catch (e) {
      setResult({ error: asApiError(e) });
    } finally {
      await finishProcessing(startedAt);
      setSending(false);
      setStep("done");
      onSettled();
    }
  }

  async function consult(id: string) {
    if (checking) return;
    setChecking(true);
    setCheckMessage("");
    try {
      const tx = await checkPendingPix(accountId, id);
      if (tx) {
        setResult({ tx });
        onSettled();
      } else {
        setCheckMessage(
          "O servidor ainda não confirmou esse Pix. Se tentar novamente, a mesma identificação continuará protegendo contra duplicidade.",
        );
      }
    } catch (e) {
      setCheckMessage(asApiError(e).message);
    } finally {
      setChecking(false);
    }
  }

  function retry() {
    inFlight.current = false;
    setCheckMessage("");
    const uncertain = result && "error" in result && result.error.uncertain;
    const kind = result && "error" in result ? result.error.kind : null;
    const lostKey = kind === "pix_key_not_found" || kind === "pix_key_changed";
    setResult(null);
    // Chave sumiu ou mudou de registro: descarta o destinatário antigo e volta à busca,
    // mantendo a chave digitada, o valor e a descrição. Com código, ele deixa de valer.
    if (lostKey) setRecipient(null);
    if (lostKey && code) setCodeError(STALE_CODE);
    setStep(uncertain ? "confirm" : lostKey ? "key" : "amount");
  }

  if (sending) return <ProcessingScreen title="Enviando Pix" />;

  if (step === "done" && result) {
    if ("error" in result) {
      const message =
        result.error.kind === "pix_key_not_found"
          ? "A chave deixou de existir antes da confirmação. Nada foi enviado. Busque o destinatário de novo."
          : undefined;
      const id = result.error.pendingPixId;
      return (
        <FailureScreen
          error={result.error}
          message={message}
          onCheck={id ? () => void consult(id) : undefined}
          checking={checking}
          checkMessage={checkMessage}
          onRetry={retry}
          onExit={onExit}
        />
      );
    }
    const tx = result.tx;
    return (
      <SuccessScreen
        title="Pix enviado"
        amountCents={tx.amountCents}
        transaction={tx}
        onExit={onExit}
        rows={[
          {
            label: "Para",
            value: tx.counterpartyName ?? recipient?.holderName,
          },
          ...(tx.pixKey && tx.pixKeyType
            ? [
                {
                  label: keyTypeLabel[tx.pixKeyType],
                  value: formatPixKey(tx.pixKeyType, tx.pixKey),
                },
              ]
            : []),
          ...(tx.description
            ? [{ label: "Descrição", value: tx.description }]
            : []),
          ...(!hideBalance
            ? [{ label: "Novo saldo", value: formatBRL(tx.balanceAfterCents) }]
            : []),
          { label: "Data", value: formatDateTime(tx.timestamp) },
          { label: "Comprovante", value: tx.transactionId, mono: true },
        ]}
      />
    );
  }

  const leave = onBack ?? (() => onExit("home"));
  const back = () => {
    if (step === "confirm") setStep("review");
    else if (step === "review") setStep("amount");
    else if (step === "amount" && !code) setStep("key");
    else leave();
  };
  const title =
    step === "review"
      ? "Revise antes de confirmar"
      : step === "confirm"
        ? "Confirme o Pix"
        : code
          ? "Pagar com código"
          : "Pix";
  const fixedAmount = code?.amountCents != null;

  return (
    <main className="screen">
      <TopBar title={title} onBack={back} disabled={sending} />

      {step === "key" && code && (
        <section className="stack">
          {codeError ? (
            <>
              <div className="empty">
                <Mascot mood="sad" size={72} />
              </div>
              <p className="alert alert--error" role="alert">
                {codeError}
              </p>
              <button className="btn btn--primary" onClick={leave}>
                Voltar
              </button>
            </>
          ) : (
            <div className="empty" role="status">
              <Mascot mood="busy" size={72} />
              <p>Consultando o destinatário do código…</p>
            </div>
          )}
        </section>
      )}

      {step === "key" && !code && (
        <>
          <form className="stack" onSubmit={submitKey} noValidate>
            {!hideBalance && (
              <p className="muted">
                Saldo disponível: <strong>{formatBRL(balanceCents)}</strong>
              </p>
            )}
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
            <button
              className="btn btn--primary"
              type="submit"
              disabled={looking}
            >
              {looking ? "Buscando…" : "Buscar destinatário"}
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
        </>
      )}

      {step === "amount" && recipient && (
        <form className="stack" onSubmit={toReview} noValidate>
          <RecipientCard
            recipient={recipient}
            onChange={code ? undefined : () => setStep("key")}
          />
          {!hideBalance && (
            <p className="muted">
              Saldo disponível: <strong>{formatBRL(balanceCents)}</strong>
            </p>
          )}
          <AmountField
            value={amountText}
            onChange={setAmountText}
            error={showErrors || fixedAmount ? amountError : null}
            locked={fixedAmount}
          />
          <div className="field">
            <label className="field__label" htmlFor="pix-description">
              Descrição (opcional)
            </label>
            <input
              id="pix-description"
              className={`input ${showErrors && note.length > MAX_DESCRIPTION ? "is-invalid" : ""}`}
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

      {step === "review" && recipient && (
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
                <dd className="mono">
                  {formatPixKey(recipient.keyType, recipient.key)}
                </dd>
              </div>
              {note && (
                <div>
                  <dt>Descrição</dt>
                  <dd>{note}</dd>
                </div>
              )}
              {!hideBalance && (
                <div>
                  <dt>Saldo após a operação</dt>
                  <dd>{formatBRL(balanceCents - cents!)}</dd>
                </div>
              )}
            </dl>
          </div>
          <p className="hint">Confira os dados antes de confirmar.</p>
          <button
            className="btn btn--primary"
            onClick={() => setStep("confirm")}
            disabled={sending}
          >
            Continuar
          </button>
          <button
            className="btn btn--ghost"
            onClick={() => setStep("amount")}
            disabled={sending}
          >
            Editar
          </button>
        </section>
      )}

      {step === "confirm" && recipient && pixData && (
        <ConfirmMovement
          accountId={accountId}
          operation={{ type: "PIX", ...pixData }}
          actionLabel="Confirmar Pix"
          onAuthorized={(token) => void send(token)}
          summary={
            <div className="card confirm-summary">
              <span className="muted">Pix para {recipient.holderName}</span>
              <strong className="review__amount">
                {formatBRL(pixData.amountCents)}
              </strong>
            </div>
          }
        />
      )}
    </main>
  );
}

function RecipientCard({
  recipient,
  onChange,
}: {
  recipient: PixRecipient;
  onChange?: () => void;
}) {
  return (
    <div className="recipient is-selected">
      <span className="recipient__avatar">
        {recipient.holderName.charAt(0)}
      </span>
      <span className="recipient__main">
        <span>{recipient.holderName}</span>
        <span className="small muted">
          {keyTypeLabel[recipient.keyType]} ·{" "}
          {formatPixKey(recipient.keyType, recipient.key)}
        </span>
      </span>
      {onChange && (
        <button type="button" className="btn btn--text" onClick={onChange}>
          Trocar
        </button>
      )}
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
      const email = demo.keys.find((k) => k.type === "EMAIL") ?? demo.keys[0];
      onCreated({
        name: demo.holderName,
        keyType: email.type,
        key: email.value,
      });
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
        <p className="hint">Crie um destinatário de exemplo para enviar Pix.</p>
      )}
      <ul>
        {contacts.map((c) => (
          <li key={c.key}>
            <button
              type="button"
              className="recipient"
              onClick={() => onPick(c)}
              disabled={disabled}
            >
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
      <button
        type="button"
        className="btn btn--secondary btn--small"
        onClick={create}
        disabled={creating}
      >
        <Icon name="plus" size={18} />
        {creating ? "Criando…" : "Criar destinatário de exemplo"}
      </button>
    </div>
  );
}
