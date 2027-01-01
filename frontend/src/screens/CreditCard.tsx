import { MoneyInput } from "../components/MoneyInput";
import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  getCreditCard,
  getCardAccess,
  listCreditInvoices,
  issueCreditCard,
  revealCardDetails,
  setCreditCardLock,
  makeCardPurchase,
  getRandomCreditPurchase,
  payCreditInvoice,
  type CreditCard,
  type CardDetails,
  type CreditInvoice,
  type CreditCatalogItem,
  type CardAccessStatus,
} from "../api";
import { formatBRL, formatAmount, parseBRL } from "../money";
import { illustrativeCardDetails } from "../demoCard";
import { asApiError } from "../useStatement";
import { Logo, Mascot } from "../components/Cloud";
import { Icon } from "../components/Icon";
import { TopBar } from "../components/TopBar";
import { Dropdown } from "../components/Dropdown";
import { CardAnticipation } from "../components/CardAnticipation";
import {
  CreditConfirmation,
  CreditLoadState,
  PendingCreditNotice,
  CreditSummary,
  creditDate,
  creditMonth,
  useCreditResource,
  type CreditAction,
} from "../components/CreditFlow";

const statusLabel = {
  OPEN: "Em aberto",
  CLOSED: "Fechada",
  PAID: "Paga",
  OVERDUE: "Em atraso",
} as const;

/** Decide only whether to ask the server for a recent read; the server verifies access itself. */
export function shouldAttemptRecentCardRead(
  accessUntil: number,
  serverAccess: CardAccessStatus | undefined,
  now: number,
): boolean {
  if (accessUntil > now) return true;
  // The server status can arrive one render before the countdown effect updates accessUntil.
  if (
    !serverAccess?.expiresAt ||
    !Number.isFinite(serverAccess.remainingSeconds) ||
    serverAccess.remainingSeconds <= 0
  )
    return false;
  return Date.parse(serverAccess.expiresAt) > now;
}

/** Use sensible payment terms and always respect the merchant's published cap. */
export function suggestedInstallments(item: CreditCatalogItem): number {
  const cents = item.amountCents;
  const suggested =
    cents <= 10000
      ? 1
      : cents <= 25000
        ? 2
        : cents <= 60000
          ? 3
          : cents <= 120000
            ? 4
            : cents <= 250000
              ? 6
              : 12;
  return Math.max(1, Math.min(suggested, item.maxInstallments));
}

function PurchaseDialog({
  item,
  loading,
  error,
  limit,
  blocked,
  term,
  onTermChange,
  onAccept,
  onDecline,
  onRetry,
}: {
  item: CreditCatalogItem | null;
  loading: boolean;
  error: string;
  limit: number;
  blocked: boolean;
  term: number;
  onTermChange: (term: number) => void;
  onAccept: () => void;
  onDecline: () => void;
  onRetry: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (typeof dialog.showModal === "function") dialog.showModal();
    if (!dialog.open) dialog.setAttribute("open", "");
  }, []);
  const fits = item && item.amountCents <= limit && !blocked;
  return (
    <dialog
      className="purchase-dialog"
      ref={ref}
      aria-labelledby="purchase-title"
      onCancel={(event) => {
        event.preventDefault();
        onDecline();
      }}
    >
      <div className="stack">
        <div className="purchase-dialog__heading">
          <h2 id="purchase-title">Uma compra do dia a dia</h2>
        </div>
        {loading ? (
          <div className="empty" role="status">
            <Mascot mood="busy" size={70} />
            <p>Preparando sua compra…</p>
          </div>
        ) : error ? (
          <p className="alert alert--error" role="alert">
            {error}
          </p>
        ) : item && !fits ? (
          <p className="alert alert--error" role="alert">
            Seu limite disponível mudou. Tente outra compra.
          </p>
        ) : (
          item && (
            <>
              <div className="catalog-story">
                <span className="catalog-tag">
                  <Icon name="card" size={17} />
                  {item.category}
                </span>
                <h3>{item.itemName}</h3>
                <p>{item.story}</p>
                <div>
                  <small>{item.merchant}</small>
                  <strong className="credit-value">
                    {formatBRL(item.amountCents)}
                  </strong>
                </div>
              </div>
              {item.maxInstallments > 1 ? (
                <Dropdown
                  label="Em quantas parcelas?"
                  value={String(term)}
                  onChange={(value) => onTermChange(Number(value))}
                  options={Array.from(
                    {
                      length: Math.min(item.maxInstallments, item.amountCents),
                    },
                    (_, i) => {
                      const parts = i + 1;
                      return {
                        value: String(parts),
                        label:
                          parts === 1
                            ? "1x no crédito · " + formatBRL(item.amountCents)
                            : parts +
                              (item.amountCents % parts
                                ? "x de até "
                                : "x de ") +
                              formatBRL(Math.ceil(item.amountCents / parts)) +
                              " sem juros",
                      };
                    },
                  )}
                />
              ) : (
                <p className="purchase-dialog__terms">1x no crédito</p>
              )}
              <button className="btn btn--primary" onClick={onAccept}>
                Está no meu orçamento
              </button>
            </>
          )
        )}
        {error && (
          <button className="btn btn--primary" onClick={onRetry}>
            Tentar novamente
          </button>
        )}
        <button className="btn btn--secondary" onClick={onDecline} autoFocus>
          {item && !loading && !error ? "Não está" : "Cancelar"}
        </button>
      </div>
    </dialog>
  );
}

function CardPreview({
  card,
  accountId,
  details,
  checking,
  onToggle,
}: {
  card: CreditCard;
  accountId: string;
  details: CardDetails | null;
  checking: boolean;
  onToggle: () => void;
}) {
  const display = details
    ? illustrativeCardDetails(details.cardNumber, accountId)
    : null;
  return (
    <section className="credit-presentation" aria-label="Cartão Nimbo">
      <div className="credit-card-scene">
        <div className={"credit-card-flipper" + (details ? " is-flipped" : "")}>
          <div
            className="credit-card-face credit-card-front"
            aria-hidden={!!details}
          >
            <span className="credit-card-brand">
              <Logo size={33} /> nimbo.
            </span>
            <span className="credit-card-limit">
              <small>Limite disponível</small>
              <strong>{formatBRL(card.availableLimitCents ?? 0)}</strong>
            </span>
            <span className="credit-card-holder">{card.holderName}</span>
          </div>
          <div
            className="credit-card-face credit-card-back"
            aria-hidden={!details}
          >
            <span className="credit-card-demo">Cartão fictício</span>
            {details && display && (
              <div className="credit-card-back-data">
                <div>
                  <small>Número do cartão</small>
                  <strong>{display.number}</strong>
                </div>
                <div className="credit-card-back-row">
                  <span>
                    <small>Validade</small>
                    <strong>{creditDate(details.expiration)}</strong>
                  </span>
                  <span>
                    <small>CVV</small>
                    <strong>{display.cvv}</strong>
                  </span>
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
      <button
        type="button"
        className="btn btn--secondary credit-eye"
        onClick={onToggle}
        aria-pressed={!!details}
        disabled={checking}
      >
        <Icon name={details ? "hide" : "show"} size={18} />
        {checking
          ? "Verificando acesso…"
          : details
            ? "Ocultar dados do cartão"
            : "Mostrar dados do cartão"}
      </button>
    </section>
  );
}

export function CreditCardScreen({
  accountId,
  onBack,
  onSettled,
}: {
  accountId: string;
  onBack: () => void;
  onSettled: () => void;
}) {
  const { data, error, loading, reload } = useCreditResource(async () => {
    const [card, invoices, access] = await Promise.all([
      getCreditCard(accountId),
      listCreditInvoices(accountId),
      getCardAccess(accountId).catch(() => ({
        expiresAt: null,
        remainingSeconds: 0,
      })),
    ]);
    return { card, invoices, access };
  });
  const [details, setDetails] = useState<CardDetails | null>(null);
  const [accessUntil, setAccessUntil] = useState(0);
  const [clockNow, setClockNow] = useState(Date.now);
  const [revealing, setRevealing] = useState(false);
  const [detailError, setDetailError] = useState("");
  const [action, setAction] = useState<CreditAction | null>(null);
  const [feedback, setFeedback] = useState("");
  const [month, setMonth] = useState("");
  const [purchaseOpen, setPurchaseOpen] = useState(false);
  const [paymentOpen, setPaymentOpen] = useState(false);
  const [catalogItem, setCatalogItem] = useState<CreditCatalogItem | null>(
    null,
  );
  const [purchaseTerm, setPurchaseTerm] = useState(1);
  const [catalogLoading, setCatalogLoading] = useState(false);
  const [catalogError, setCatalogError] = useState("");
  const pickingCatalog = useRef(false);
  const previousCatalog = useRef<string | undefined>(undefined);
  const [paymentAmount, setPaymentAmount] = useState("");
  const [formError, setFormError] = useState("");
  const revealEpoch = useRef(0);
  const detailConfirmation = useRef(false);

  function hideDetails() {
    revealEpoch.current++;
    setDetails(null);
  }
  useEffect(() => {
    function hideOnBackground() {
      if (document.visibilityState === "visible") return;
      hideDetails();
      if (detailConfirmation.current) {
        detailConfirmation.current = false;
        setAction(null);
      }
    }
    function pageHide() {
      hideDetails();
      if (detailConfirmation.current) {
        detailConfirmation.current = false;
        setAction(null);
      }
    }
    document.addEventListener("visibilitychange", hideOnBackground);
    window.addEventListener("pagehide", pageHide);
    return () => {
      revealEpoch.current++;
      detailConfirmation.current = false;
      document.removeEventListener("visibilitychange", hideOnBackground);
      window.removeEventListener("pagehide", pageHide);
    };
  }, []);

  // Server expiry is authoritative. The countdown is local UI state and never a credential.
  function updateAccess(expiresAt: string | null, seconds: number) {
    const now = Date.now();
    const serverExpiry = expiresAt ? Date.parse(expiresAt) : 0;
    setClockNow(now);
    setAccessUntil(
      seconds > 0 && Number.isFinite(serverExpiry)
        ? Math.max(now, Math.min(serverExpiry, now + seconds * 1000))
        : 0,
    );
  }
  useEffect(() => {
    if (data?.access)
      updateAccess(data.access.expiresAt, data.access.remainingSeconds);
  }, [data?.access]);
  useEffect(() => {
    if (!accessUntil) return;
    const timer = window.setInterval(() => {
      const now = Date.now();
      setClockNow(now);
      if (now >= accessUntil) {
        setAccessUntil(0);
        hideDetails();
      }
    }, 250);
    return () => window.clearInterval(timer);
  }, [accessUntil]);
  const accessRemaining = Math.max(
    0,
    Math.ceil((accessUntil - clockNow) / 1000),
  );
  const countdown =
    Math.floor(accessRemaining / 60) +
    ":" +
    String(accessRemaining % 60).padStart(2, "0");

  function start(next: CreditAction) {
    hideDetails();
    setFeedback("");
    setFormError("");
    setAction(next);
  }
  function cancel() {
    hideDetails();
    detailConfirmation.current = false;
    setAction(null);
    void reload();
  }
  function finish() {
    detailConfirmation.current = false;
    setAction(null);
  }
  function settled(message: string) {
    setFeedback(message);
    onSettled();
    void reload();
  }

  if (action)
    return (
      <CreditConfirmation
        accountId={accountId}
        action={action}
        onCancel={cancel}
        onDone={finish}
      />
    );
  const card = data?.card;
  const invoices = data?.invoices ?? [];
  const selected =
    invoices.find((i) => i.month === month) ??
    invoices.find((i) => i.month === card?.dueDate.slice(0, 7)) ??
    invoices[0];
  const money = (value: number | null | undefined) => formatBRL(value ?? 0);

  function beginDetailsConfirmation() {
    const epoch = revealEpoch.current + 1;
    start({
      title: "Dados do cartão",
      label: "Mostrar dados",
      operation: { type: "CARD_DETAILS" },
      summary: (
        <CreditSummary
          title="Confirme sua identidade"
          detail="Consulte os dados do cartão por 5 minutos. Compras e pagamentos ainda exigem confirmação."
        />
      ),
      run: async (token) => {
        const revealed = await revealCardDetails(accountId, token);
        if (
          epoch === revealEpoch.current &&
          document.visibilityState === "visible"
        ) {
          updateAccess(
            revealed.accessExpiresAt,
            revealed.accessRemainingSeconds,
          );
          setDetails(revealed);
        }
      },
    });
    detailConfirmation.current = true;
  }
  async function toggleDetails() {
    if (details) {
      hideDetails();
      return;
    }
    if (revealing) return;
    setDetailError("");
    if (!shouldAttemptRecentCardRead(accessUntil, data?.access, Date.now())) {
      setAccessUntil(0);
      beginDetailsConfirmation();
      return;
    }
    const epoch = ++revealEpoch.current;
    setRevealing(true);
    try {
      // A recent server-side verification allows viewing only; never reuse movement tokens.
      const revealed = await revealCardDetails(accountId);
      if (
        epoch === revealEpoch.current &&
        document.visibilityState === "visible"
      ) {
        updateAccess(revealed.accessExpiresAt, revealed.accessRemainingSeconds);
        setDetails(revealed);
      }
    } catch (e) {
      if (
        epoch !== revealEpoch.current ||
        document.visibilityState !== "visible"
      )
        return;
      const error = asApiError(e);
      if (error.kind === "authorization") {
        setAccessUntil(0);
        beginDetailsConfirmation();
      } else {
        setDetailError(error.message);
      }
    } finally {
      setRevealing(false);
    }
  }
  function issue() {
    start({
      title: "Emitir cartão",
      label: "Emitir cartão",
      operation: { type: "CARD_ISSUE" },
      summary: (
        <CreditSummary
          title="Seu cartão Nimbo"
          value={money(card?.totalLimitCents)}
          detail="Seu limite inicial para compras."
        />
      ),
      run: async (token) => {
        await issueCreditCard(accountId, token);
        settled("Seu cartão está pronto!");
      },
    });
  }
  function lock() {
    if (!card) return;
    const next = !card.locked;
    const label = next ? "Bloquear cartão" : "Desbloquear cartão";
    start({
      title: label,
      label,
      operation: { type: next ? "CARD_LOCK" : "CARD_UNLOCK" },
      summary: (
        <CreditSummary
          title={label}
          detail={
            next
              ? "Novas compras serão bloqueadas. Suas faturas e parcelas continuarão disponíveis."
              : "Se houver faturas ou parcelas vencidas, o cartão continuará bloqueado até o pagamento."
          }
        />
      ),
      run: async (token) => {
        await setCreditCardLock(accountId, next, token);
        settled(next ? "Cartão bloqueado." : "Bloqueio voluntário removido.");
      },
    });
  }
  async function drawPurchase() {
    if (pickingCatalog.current) return;
    hideDetails();
    setPurchaseOpen(true);
    setPaymentOpen(false);
    setFormError("");
    setFeedback("");
    setCatalogError("");
    setCatalogLoading(true);
    setCatalogItem(null);
    pickingCatalog.current = true;
    try {
      const drawn = await getRandomCreditPurchase(
        accountId,
        previousCatalog.current,
      );
      previousCatalog.current = drawn.catalogId;
      setPurchaseTerm(suggestedInstallments(drawn));
      setCatalogItem(drawn);
    } catch (e) {
      setCatalogError(asApiError(e).message);
      setCatalogItem(null);
    } finally {
      pickingCatalog.current = false;
      setCatalogLoading(false);
    }
  }

  function submitPurchase() {
    const chosen = catalogItem;
    if (
      !chosen ||
      catalogLoading ||
      card?.blocked ||
      chosen.amountCents > (card?.availableLimitCents ?? 0) ||
      !Number.isInteger(purchaseTerm) ||
      purchaseTerm < 1 ||
      purchaseTerm > Math.min(chosen.maxInstallments, chosen.amountCents)
    ) {
      setFormError(
        "Escolha uma compra dentro do seu limite e das condições disponíveis.",
      );
      return;
    }
    const amount = chosen.amountCents,
      shop = chosen.merchant,
      term = purchaseTerm;
    setPurchaseOpen(false);
    start({
      title: "Confirmar compra",
      label: "Confirmar compra",
      operation: {
        type: "CARD_PURCHASE",
        amountCents: amount,
        description: shop,
        installments: term,
        toAccountId: chosen.catalogId,
      },
      summary: (
        <section className="card stack">
          <span className="hint">
            {chosen.category} · {shop}
          </span>
          <h2>{chosen.itemName}</h2>
          <p className="muted">{chosen.story}</p>
          <strong className="credit-value">{formatBRL(amount)}</strong>
          <p className="hint">
            {term === 1
              ? "À vista no cartão de crédito."
              : term +
                " parcelas sem juros. O valor total será reservado no limite."}
          </p>
        </section>
      ),
      run: async (token) => {
        await makeCardPurchase(
          accountId,
          amount,
          shop,
          term,
          token,
          chosen.catalogId,
        );
        setPurchaseOpen(false);
        setCatalogItem(null);
        settled("Compra simulada aprovada!");
      },
    });
  }
  function submitPayment(event: FormEvent, invoice: CreditInvoice) {
    event.preventDefault();
    const amount = parseBRL(paymentAmount);
    if (!amount || amount > invoice.remainingCents) {
      setFormError("Digite um valor entre R$ 0,01 e o saldo da fatura.");
      return;
    }
    start({
      title: "Pagar fatura",
      label: "Pagar fatura",
      operation: {
        type: "CARD_PAYMENT",
        amountCents: amount,
        description: invoice.month,
      },
      summary: (
        <CreditSummary
          title={"Fatura de " + creditMonth(invoice.month)}
          value={formatBRL(amount)}
          detail="O valor será debitado da sua conta e liberado no limite do cartão."
        />
      ),
      run: async (token) => {
        await payCreditInvoice(accountId, invoice.month, amount, token);
        setPaymentOpen(false);
        settled("Pagamento de fatura concluído!");
      },
    });
  }
  return (
    <main className="screen credit-screen">
      <TopBar
        title="Cartão de crédito"
        onBack={() => {
          hideDetails();
          onBack();
        }}
      />
      <PendingCreditNotice accountId={accountId} onRefresh={reload} />
      {!card && (
        <CreditLoadState
          loading={loading}
          error={error}
          onRetry={() => void reload()}
        />
      )}
      {card && (
        <>
          {error && (
            <p className="alert alert--error" role="alert">
              {error}
            </p>
          )}
          {feedback && (
            <div className="credit-feedback" role="status">
              <Mascot mood="happy" size={45} />
              <span>{feedback}</span>
            </div>
          )}
          {!card.issued ? (
            <section className="card stack credit-offer">
              <Mascot mood="calm" size={94} />
              <h2>Seu crédito começa aqui</h2>
              <p className="muted">
                Emita seu cartão virtual e acompanhe suas compras e faturas.
              </p>
              <span className="hint">Limite inicial</span>
              <strong className="credit-value">
                {money(card.totalLimitCents)}
              </strong>
              <button
                className="btn btn--primary"
                onClick={issue}
                disabled={card.blocked || loading}
              >
                Emitir cartão
              </button>
              {card.blocked && (
                <p className="alert alert--error">
                  Regularize suas parcelas em atraso antes de emitir o cartão.
                </p>
              )}
            </section>
          ) : (
            <>
              <CardPreview
                accountId={accountId}
                card={card}
                details={details}
                checking={revealing}
                onToggle={() => void toggleDetails()}
              />
              <p
                className={
                  "card-access-timer" +
                  (accessRemaining > 0 ? " is-active" : "")
                }
              >
                <Icon name="lock" size={14} />
                {accessRemaining > 0
                  ? "Dados disponíveis por " + countdown
                  : "Confirme uma vez para ver os dados por 5 minutos."}
              </p>
              {detailError && (
                <p className="alert alert--error" role="alert">
                  {detailError}
                </p>
              )}
              <div className="card stack credit-limit-panel">
                <div className="section-head">
                  <h2>Seu limite</h2>
                  <button
                    className="icon-btn"
                    aria-label="Atualizar cartão"
                    onClick={() => void reload()}
                    disabled={loading}
                  >
                    <Icon name="refresh" size={18} />
                  </button>
                </div>
                <div
                  className="credit-progress"
                  role="progressbar"
                  aria-label="Percentual utilizado"
                  aria-valuemin={0}
                  aria-valuemax={100}
                  aria-valuenow={Math.round(
                    ((card.usedLimitCents ?? 0) * 100) /
                      Math.max(1, card.totalLimitCents ?? 0),
                  )}
                >
                  <span
                    style={{
                      width:
                        Math.min(
                          100,
                          ((card.usedLimitCents ?? 0) * 100) /
                            Math.max(1, card.totalLimitCents ?? 0),
                        ) + "%",
                    }}
                  />
                </div>
                <div className="credit-two-col">
                  <div>
                    <small>Utilizado</small>
                    <strong>{money(card.usedLimitCents)}</strong>
                  </div>
                  <div>
                    <small>Limite total</small>
                    <strong>{money(card.totalLimitCents)}</strong>
                  </div>
                </div>
                {card.blocked && (
                  <p className="alert alert--error" role="status">
                    {card.locked
                      ? "Cartão bloqueado por você."
                      : "Cartão bloqueado por pendências em atraso."}
                  </p>
                )}
              </div>
              <section className="card stack">
                <div className="section-head">
                  <h2>Fatura atual</h2>
                  <span className="badge">Crédito</span>
                </div>
                <strong className="credit-value">
                  {money(card.currentInvoiceCents)}
                </strong>
                <div className="credit-two-col">
                  <div>
                    <small>Fechamento</small>
                    <strong>{creditDate(card.closingDate)}</strong>
                  </div>
                  <div>
                    <small>Vencimento</small>
                    <strong>{creditDate(card.dueDate)}</strong>
                  </div>
                </div>
                <button
                  className="btn btn--primary"
                  disabled={card.blocked || loading || catalogLoading}
                  onClick={() => void drawPurchase()}
                >
                  <Icon name="plus" size={18} />
                  {catalogLoading ? "Sorteando compra…" : "Simular compra"}
                </button>
                <button
                  className="btn btn--secondary"
                  onClick={lock}
                  disabled={loading}
                >
                  <Icon name="lock" size={18} />
                  {card.locked ? "Desbloquear cartão" : "Bloquear cartão"}
                </button>
                {purchaseOpen && (
                  <PurchaseDialog
                    item={catalogItem}
                    loading={catalogLoading}
                    error={catalogError || formError}
                    limit={card.availableLimitCents ?? 0}
                    blocked={card.blocked || loading}
                    term={purchaseTerm}
                    onTermChange={setPurchaseTerm}
                    onAccept={submitPurchase}
                    onDecline={() => {
                      setPurchaseOpen(false);
                      setCatalogItem(null);
                    }}
                    onRetry={() => void drawPurchase()}
                  />
                )}
              </section>
              {invoices.some(
                (invoice) =>
                  invoice.dueDate > card.dueDate && invoice.remainingCents > 0,
              ) && (
                <CardAnticipation
                  accountId={accountId}
                  onReview={start}
                  onSettled={settled}
                  disabled={loading}
                />
              )}
              <section className="card stack">
                <h2>Minhas faturas</h2>
                {!invoices.length && (
                  <p className="muted">
                    Nenhuma fatura registrada. Suas compras aparecerão aqui.
                  </p>
                )}
                {selected && (
                  <>
                    <Dropdown
                      label="Escolha a fatura"
                      value={selected.month}
                      onChange={(value) => {
                        hideDetails();
                        setMonth(value);
                        setPaymentOpen(false);
                        setFormError("");
                      }}
                      options={invoices.map((i) => ({
                        value: i.month,
                        label: creditMonth(i.month),
                      }))}
                    />
                    <span
                      className={
                        "credit-invoice-status status-" +
                        selected.status.toLowerCase()
                      }
                    >
                      {statusLabel[selected.status]}
                    </span>
                    <strong className="credit-value">
                      {money(selected.remainingCents)}
                    </strong>
                    <dl className="details">
                      <div>
                        <dt>Total</dt>
                        <dd>{money(selected.totalCents)}</dd>
                      </div>
                      <div>
                        <dt>Pago</dt>
                        <dd>
                          {money(
                            selected.paidCents - (selected.discountCents ?? 0),
                          )}
                        </dd>
                      </div>
                      {!!selected.discountCents && (
                        <div>
                          <dt>Desconto na antecipação</dt>
                          <dd>{money(selected.discountCents)}</dd>
                        </div>
                      )}
                      <div>
                        <dt>Vencimento</dt>
                        <dd>{creditDate(selected.dueDate)}</dd>
                      </div>
                    </dl>
                    <ul className="credit-purchases">
                      {selected.purchases.map((p) => (
                        <li key={p.purchaseId + ":" + p.installmentNumber}>
                          <span>
                            <strong>{p.itemName ?? p.merchant}</strong>
                            <small>
                              {p.itemName ? p.merchant + " · " : ""}Parcela{" "}
                              {p.installmentNumber}/{p.installments}
                            </small>
                            {!!p.anticipatedCents && (
                              <small>
                                {p.anticipatedCents === p.amountCents
                                  ? "Antecipada"
                                  : "Antecipado: " + money(p.anticipatedCents)}
                              </small>
                            )}
                          </span>
                          <strong>{money(p.amountCents)}</strong>
                        </li>
                      ))}
                    </ul>
                    {selected.remainingCents > 0 && (
                      <button
                        className="btn btn--primary"
                        disabled={loading}
                        onClick={() => {
                          hideDetails();
                          setPaymentOpen(true);
                          setPurchaseOpen(false);
                          setPaymentAmount(
                            formatAmount(selected.remainingCents),
                          );
                          setFormError("");
                        }}
                      >
                        Pagar fatura
                      </button>
                    )}
                    {paymentOpen && selected.remainingCents > 0 && (
                      <form
                        className="stack credit-form"
                        onSubmit={(e) => submitPayment(e, selected)}
                      >
                        <h3>Quanto deseja pagar?</h3>
                        <label className="field">
                          <span className="field__label">
                            Valor do pagamento
                          </span>
                          <span className="money-input">
                            <span
                              className="money-input__prefix"
                              aria-hidden="true"
                            >
                              R$
                            </span>
                            <MoneyInput
                              aria-label="Valor do pagamento"
                              value={paymentAmount}
                              onValueChange={setPaymentAmount}
                              placeholder="0,00"
                            />
                          </span>
                        </label>
                        <button
                          className="btn btn--text"
                          type="button"
                          onClick={() =>
                            setPaymentAmount(
                              formatAmount(selected.remainingCents),
                            )
                          }
                        >
                          Pagar valor total
                        </button>
                        {formError && (
                          <p className="alert alert--error" role="alert">
                            {formError}
                          </p>
                        )}
                        <button
                          className="btn btn--primary"
                          type="submit"
                          disabled={loading}
                        >
                          Revisar pagamento
                        </button>
                      </form>
                    )}
                  </>
                )}
              </section>
            </>
          )}
        </>
      )}
    </main>
  );
}
