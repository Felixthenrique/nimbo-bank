import { useEffect, useRef, useState, type FormEvent } from 'react';
import {
  getCreditCard, getCardAccess, listCreditInvoices, issueCreditCard, revealCardDetails, setCreditCardLock,
  makeCardPurchase, getRandomCreditPurchase, payCreditInvoice, type CreditCard, type CardDetails, type CreditInvoice, type CreditCatalogItem, type CardAccessStatus,
} from '../api';
import { formatBRL, formatAmount, parseBRL } from '../money';
import { asApiError } from '../useStatement';
import { Logo, Mascot } from '../components/Cloud';
import { Icon } from '../components/Icon';
import { TopBar } from '../components/TopBar';
import { CreditConfirmation, CreditLoadState, PendingCreditNotice, CreditSummary, creditDate, creditMonth, useCreditResource, type CreditAction } from '../components/CreditFlow';

const statusLabel = { OPEN: 'Em aberto', CLOSED: 'Fechada', PAID: 'Paga', OVERDUE: 'Em atraso' } as const;

/** Decide only whether to ask the server for a recent read; the server verifies access itself. */
export function shouldAttemptRecentCardRead(accessUntil: number, serverAccess: CardAccessStatus | undefined, now: number): boolean {
  if (accessUntil > now) return true;
  // The server status can arrive one render before the countdown effect updates accessUntil.
  if (!serverAccess?.expiresAt || !Number.isFinite(serverAccess.remainingSeconds) || serverAccess.remainingSeconds <= 0) return false;
  return Date.parse(serverAccess.expiresAt) > now;
}

function CardPreview({ card, details, checking, onToggle }: { card: CreditCard; details: CardDetails | null; checking: boolean; onToggle: () => void }) {
  return <section className="credit-presentation" aria-label="Cartão Nimbo">
    <div className="credit-card-scene">
      <div className={'credit-card-flipper' + (details ? ' is-flipped' : '')}>
        <div className="credit-card-face credit-card-front" aria-hidden={!!details}>
          <span className="credit-card-brand"><Logo size={33} /> nimbo.</span>
          <span className="credit-card-limit"><small>Limite disponível</small><strong>{formatBRL(card.availableLimitCents ?? 0)}</strong></span>
          <span className="credit-card-holder">{card.holderName}</span>
        </div>
        <div className="credit-card-face credit-card-back" aria-hidden={!details}>
          <span className="credit-card-demo">Cartão fictício</span>
          {details && <div className="credit-card-back-data">
            <div><small>Número do cartão</small><strong>{details.cardNumber}</strong></div>
            <div className="credit-card-back-row"><span><small>Validade</small><strong>{creditDate(details.expiration)}</strong></span><span><small>CVV fictício</small><strong>{details.cvv}</strong></span></div>
          </div>}
        </div>
      </div>
    </div>
    <button type="button" className="btn btn--secondary credit-eye" onClick={onToggle} aria-pressed={!!details} disabled={checking}>
      <Icon name={details ? 'hide' : 'show'} size={18} />{checking ? 'Verificando acesso…' : details ? 'Ocultar dados do cartão' : 'Mostrar dados do cartão'}
    </button>
  </section>;
}

export function CreditCardScreen({ accountId, onBack, onSettled }: { accountId: string; onBack: () => void; onSettled: () => void }) {
  const { data, error, loading, reload } = useCreditResource(async () => {
    const [card, invoices, access] = await Promise.all([getCreditCard(accountId), listCreditInvoices(accountId),
      getCardAccess(accountId).catch(() => ({ expiresAt: null, remainingSeconds: 0 }))]);
    return { card, invoices, access };
  });
  const [details, setDetails] = useState<CardDetails | null>(null);
  const [accessUntil, setAccessUntil] = useState(0);
  const [clockNow, setClockNow] = useState(Date.now);
  const [revealing, setRevealing] = useState(false);
  const [detailError, setDetailError] = useState('');
  const [action, setAction] = useState<CreditAction | null>(null);
  const [feedback, setFeedback] = useState('');
  const [month, setMonth] = useState('');
  const [purchaseOpen, setPurchaseOpen] = useState(false);
  const [paymentOpen, setPaymentOpen] = useState(false);
  const [catalogItem, setCatalogItem] = useState<CreditCatalogItem | null>(null);
  const [catalogLoading, setCatalogLoading] = useState(false);
  const [catalogError, setCatalogError] = useState('');
  const pickingCatalog = useRef(false);
  const previousCatalog = useRef<string | undefined>(undefined);
  const [installments, setInstallments] = useState(1);
  const [paymentAmount, setPaymentAmount] = useState('');
  const [formError, setFormError] = useState('');
  const revealEpoch = useRef(0);
  const detailConfirmation = useRef(false);

  function hideDetails() {
    revealEpoch.current++;
    setDetails(null);
  }
  useEffect(() => {
    function hideOnBackground() {
      if (document.visibilityState === 'visible') return;
      hideDetails();
      if (detailConfirmation.current) { detailConfirmation.current = false; setAction(null); }
    }
    function pageHide() { hideDetails(); if (detailConfirmation.current) { detailConfirmation.current = false; setAction(null); } }
    document.addEventListener('visibilitychange', hideOnBackground);
    window.addEventListener('pagehide', pageHide);
    return () => {
      revealEpoch.current++;
      detailConfirmation.current = false;
      document.removeEventListener('visibilitychange', hideOnBackground);
      window.removeEventListener('pagehide', pageHide);
    };
  }, []);

  // Server expiry is authoritative. The countdown is local UI state and never a credential.
  function updateAccess(expiresAt: string | null, seconds: number) {
    const now = Date.now();
    const serverExpiry = expiresAt ? Date.parse(expiresAt) : 0;
    setClockNow(now);
    setAccessUntil(seconds > 0 && Number.isFinite(serverExpiry) ? Math.max(now, Math.min(serverExpiry, now + seconds * 1000)) : 0);
  }
  useEffect(() => {
    if (data?.access) updateAccess(data.access.expiresAt, data.access.remainingSeconds);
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
  const accessRemaining = Math.max(0, Math.ceil((accessUntil - clockNow) / 1000));
  const countdown = Math.floor(accessRemaining / 60) + ':' + String(accessRemaining % 60).padStart(2, '0');

  function start(next: CreditAction) {
    hideDetails(); setFeedback(''); setFormError(''); setAction(next);
  }
  function cancel() {
    hideDetails(); detailConfirmation.current = false; setAction(null); void reload();
  }
  function finish() { detailConfirmation.current = false; setAction(null); }
  function settled(message: string) {
    setFeedback(message); onSettled(); void reload();
  }

  if (action) return <CreditConfirmation accountId={accountId} action={action} onCancel={cancel} onDone={finish} />;
  const card = data?.card;
  const invoices = data?.invoices ?? [];
  const selected = invoices.find(i => i.month === month) ?? invoices.find(i => i.month === card?.dueDate.slice(0, 7)) ?? invoices[0];
  const money = (value: number | null | undefined) => formatBRL(value ?? 0);

  function beginDetailsConfirmation() {
    const epoch = revealEpoch.current + 1;
    start({
      title: 'Dados do cartão', label: 'Mostrar dados', operation: { type: 'CARD_DETAILS' },
      summary: <CreditSummary title="Confirme sua identidade" detail="Você poderá conferir os dados fictícios do cartão por 5 minutos sem digitar o PIN novamente. Compras e pagamentos continuam exigindo confirmação." />,
      run: async token => {
        const revealed = await revealCardDetails(accountId, token);
        if (epoch === revealEpoch.current && document.visibilityState === 'visible') {
          updateAccess(revealed.accessExpiresAt, revealed.accessRemainingSeconds);
          setDetails(revealed);
        }
      },
    });
    detailConfirmation.current = true;
  }
  async function toggleDetails() {
    if (details) { hideDetails(); return; }
    if (revealing) return;
    setDetailError('');
    if (!shouldAttemptRecentCardRead(accessUntil, data?.access, Date.now())) {
      setAccessUntil(0);
      beginDetailsConfirmation(); return;
    }
    const epoch = ++revealEpoch.current;
    setRevealing(true);
    try {
      // A recent server-side verification allows viewing only; never reuse movement tokens.
      const revealed = await revealCardDetails(accountId);
      if (epoch === revealEpoch.current && document.visibilityState === 'visible') {
        updateAccess(revealed.accessExpiresAt, revealed.accessRemainingSeconds);
        setDetails(revealed);
      }
    } catch (e) {
      if (epoch !== revealEpoch.current || document.visibilityState !== 'visible') return;
      const error = asApiError(e);
      if (error.kind === 'authorization') {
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
    start({ title: 'Emitir cartão', label: 'Emitir cartão', operation: { type: 'CARD_ISSUE' },
      summary: <CreditSummary title="Seu cartão Nimbo" value={money(card?.totalLimitCents)} detail="Limite inicial disponível para compras fictícias." />,
      run: async token => { await issueCreditCard(accountId, token); settled('Seu cartão está pronto!'); },
    });
  }
  function lock() {
    if (!card) return;
    const next = !card.locked;
    const label = next ? 'Bloquear cartão' : 'Desbloquear cartão';
    start({ title: label, label, operation: { type: next ? 'CARD_LOCK' : 'CARD_UNLOCK' },
      summary: <CreditSummary title={label} detail={next ? 'Novas compras serão bloqueadas. Suas faturas e parcelas continuarão disponíveis.' : 'Se houver faturas ou parcelas vencidas, o cartão continuará bloqueado até o pagamento.'} />,
      run: async token => { await setCreditCardLock(accountId, next, token); settled(next ? 'Cartão bloqueado.' : 'Bloqueio voluntário removido.'); },
    });
  }
  async function drawPurchase() {
    if (pickingCatalog.current) return;
    hideDetails();
    setPurchaseOpen(true);
    setPaymentOpen(false);
    setFormError('');
    setFeedback('');
    setCatalogError('');
    setCatalogLoading(true);
    pickingCatalog.current = true;
    try {
      const drawn = await getRandomCreditPurchase(accountId, previousCatalog.current);
      previousCatalog.current = drawn.catalogId;
      setCatalogItem(drawn);
      setInstallments(1);
    } catch (e) {
      setCatalogError(asApiError(e).message);
      setCatalogItem(null);
    } finally {
      pickingCatalog.current = false;
      setCatalogLoading(false);
    }
  }

  function submitPurchase(event: FormEvent) {
    event.preventDefault();
    const chosen = catalogItem;
    if (!chosen || catalogLoading || chosen.amountCents > (card?.availableLimitCents ?? 0) ||
        installments < 1 || installments > chosen.maxInstallments) {
      setFormError('Escolha uma compra dentro do seu limite e das condições disponíveis.'); return;
    }
    const amount = chosen.amountCents, shop = chosen.merchant, term = installments;
    start({ title: 'Confirmar compra', label: 'Confirmar compra',
      operation: { type: 'CARD_PURCHASE', amountCents: amount, description: shop, installments: term, toAccountId: chosen.catalogId },
      summary: <section className="card stack">
        <span className="hint">{chosen.category} · {shop}</span><h2>{chosen.itemName}</h2>
        <p className="muted">{chosen.story}</p><strong className="credit-value">{formatBRL(amount)}</strong>
        <p className="hint">{term === 1 ? 'À vista no cartão de crédito fictício.' : term + ' parcelas sem juros. O valor total será reservado no limite.'}</p>
      </section>,
      run: async token => {
        await makeCardPurchase(accountId, amount, shop, term, token, chosen.catalogId);
        setPurchaseOpen(false); setCatalogItem(null); settled('Compra simulada aprovada!');
      },
    });
  }
  function submitPayment(event: FormEvent, invoice: CreditInvoice) {
    event.preventDefault();
    const amount = parseBRL(paymentAmount);
    if (!amount || amount > invoice.remainingCents) { setFormError('Digite um valor entre R$ 0,01 e o saldo da fatura.'); return; }
    start({ title: 'Pagar fatura', label: 'Pagar fatura', operation: { type: 'CARD_PAYMENT', amountCents: amount, description: invoice.month },
      summary: <CreditSummary title={'Fatura de ' + creditMonth(invoice.month)} value={formatBRL(amount)} detail="O valor será debitado da sua conta e liberado no limite do cartão." />,
      run: async token => { await payCreditInvoice(accountId, invoice.month, amount, token); setPaymentOpen(false); settled('Pagamento de fatura concluído!'); },
    });
  }
  return <main className="screen credit-screen">
    <TopBar title="Cartão de crédito" onBack={() => { hideDetails(); onBack(); }} />
    <PendingCreditNotice accountId={accountId} onRefresh={reload} />
    {!card && <CreditLoadState loading={loading} error={error} onRetry={() => void reload()} />}
    {card && <>
      {error && <p className="alert alert--error" role="alert">{error}</p>}
      {feedback && <div className="credit-feedback" role="status"><Mascot mood="happy" size={45} /><span>{feedback}</span></div>}
      {!card.issued ? <section className="card stack credit-offer">
        <Mascot mood="calm" size={94} />
        <h2>Seu crédito começa aqui</h2>
        <p className="muted">Emita seu cartão virtual Nimbo e use o limite para compras simuladas.</p>
        <span className="hint">Limite inicial</span><strong className="credit-value">{money(card.totalLimitCents)}</strong>
        <button className="btn btn--primary" onClick={issue} disabled={card.blocked || loading}>Emitir cartão</button>
        {card.blocked && <p className="alert alert--error">Regularize suas parcelas em atraso antes de emitir o cartão.</p>}
      </section> : <>
        <CardPreview card={card} details={details} checking={revealing} onToggle={() => void toggleDetails()} />
        <p className={'card-access-timer'+(accessRemaining > 0 ? ' is-active' : '')}>
          <Icon name="lock" size={14} />{accessRemaining > 0 ? 'Dados disponíveis por ' + countdown : 'Confirme uma vez para ver os dados por 5 minutos.'}
        </p>
        {detailError && <p className="alert alert--error" role="alert">{detailError}</p>}
        <div className="card stack credit-limit-panel">
          <div className="section-head"><h2>Seu limite</h2><button className="icon-btn" aria-label="Atualizar cartão" onClick={() => void reload()} disabled={loading}><Icon name="refresh" size={18} /></button></div>
          <div className="credit-progress" role="progressbar" aria-label="Percentual utilizado" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round((card.usedLimitCents ?? 0) * 100 / Math.max(1, card.totalLimitCents ?? 0))}><span style={{ width: Math.min(100, (card.usedLimitCents ?? 0) * 100 / Math.max(1, card.totalLimitCents ?? 0)) + '%' }} /></div>
          <div className="credit-two-col"><div><small>Utilizado</small><strong>{money(card.usedLimitCents)}</strong></div><div><small>Limite total</small><strong>{money(card.totalLimitCents)}</strong></div></div>
          {card.blocked && <p className="alert alert--error" role="status">{card.locked ? 'Cartão bloqueado por você.' : 'Cartão bloqueado por pendências em atraso.'}</p>}
        </div>
        <section className="card stack">
          <div className="section-head"><h2>Fatura atual</h2><span className="badge">Crédito</span></div>
          <strong className="credit-value">{money(card.currentInvoiceCents)}</strong>
          <div className="credit-two-col"><div><small>Fechamento</small><strong>{creditDate(card.closingDate)}</strong></div><div><small>Vencimento</small><strong>{creditDate(card.dueDate)}</strong></div></div>
          <button className="btn btn--primary" disabled={card.blocked || loading || catalogLoading} onClick={() => void drawPurchase()}><Icon name="plus" size={18} />{catalogLoading ? 'Sorteando compra…' : 'Simular compra'}</button>
          <button className="btn btn--secondary" onClick={lock} disabled={loading}><Icon name="lock" size={18} />{card.locked ? 'Desbloquear cartão' : 'Bloquear cartão'}</button>
          {purchaseOpen && <form className="stack credit-form" onSubmit={submitPurchase}>
            <div className="section-head"><h3>Uma compra do dia a dia</h3><button className="btn btn--text" type="button" onClick={() => setPurchaseOpen(false)}>Fechar</button></div>
            {catalogLoading && <div className="empty" role="status"><Mascot mood="busy" size={64} /><p>Sorteando uma situação…</p></div>}
            {catalogError && <p className="alert alert--error" role="alert">{catalogError}</p>}
            {catalogItem && !catalogLoading && <>
              <div className="catalog-story">
                <span className="catalog-tag"><Icon name="card" size={17}/>{catalogItem.category}</span>
                <h3>{catalogItem.itemName}</h3>
                <p>{catalogItem.story}</p>
                <div><small>{catalogItem.merchant}</small><strong className="credit-value">{money(catalogItem.amountCents)}</strong></div>
              </div>
              {catalogItem.amountCents > (card.availableLimitCents ?? 0) ? <div className="alert alert--error" role="alert">
                <strong>Limite insuficiente</strong><p>Faltam {money(catalogItem.amountCents - (card.availableLimitCents ?? 0))}. Sorteie outra compra para encontrar um valor que caiba no seu limite.</p>
              </div> : catalogItem.maxInstallments === 1 ? <div className="catalog-installment-note"><Icon name="check" size={18}/><span><strong>1x no crédito</strong><small>Este estabelecimento não oferece parcelamento.</small></span></div> :
                <label className="field"><span className="field__label">Como deseja pagar?</span>
                  <select value={installments} onChange={e => setInstallments(Number(e.target.value))}>
                    {Array.from({length:catalogItem.maxInstallments},(_,i)=>i+1).map(n=><option key={n} value={n}>{n===1?'1x à vista':n+'x '+(catalogItem.amountCents % n ? 'a partir de ' : 'de ')+money(Math.floor(catalogItem.amountCents/n))}</option>)}
                  </select>
                </label>}
              {formError && <p className="alert alert--error" role="alert">{formError}</p>}
              <button type="submit" className="btn btn--primary" disabled={card.blocked || loading || catalogItem.amountCents>(card.availableLimitCents??0)}>Revisar compra</button>
            </>}
            <button type="button" className="btn btn--secondary" disabled={catalogLoading} onClick={() => void drawPurchase()}><Icon name="shuffle" size={18}/>Sortear outra compra</button>
          </form>}
        </section>
        <section className="card stack">
          <h2>Minhas faturas</h2>
          {!invoices.length && <p className="muted">Nenhuma fatura registrada. Suas compras aparecerão aqui.</p>}
          {selected && <>
            <label className="field"><span className="field__label">Escolha a fatura</span><select value={selected.month} onChange={e => { hideDetails(); setMonth(e.target.value); setPaymentOpen(false); setFormError(''); }}>{invoices.map(i => <option key={i.month} value={i.month}>{creditMonth(i.month)}</option>)}</select></label>
            <span className={'credit-invoice-status status-' + selected.status.toLowerCase()}>{statusLabel[selected.status]}</span>
            <strong className="credit-value">{money(selected.remainingCents)}</strong>
            <dl className="details"><div><dt>Total</dt><dd>{money(selected.totalCents)}</dd></div><div><dt>Pago</dt><dd>{money(selected.paidCents)}</dd></div><div><dt>Vencimento</dt><dd>{creditDate(selected.dueDate)}</dd></div></dl>
            <ul className="credit-purchases">{selected.purchases.map(p => <li key={p.purchaseId + ':' + p.installmentNumber}><span><strong>{p.itemName ?? p.merchant}</strong><small>{p.itemName ? p.merchant + ' · ' : ''}Parcela {p.installmentNumber}/{p.installments}</small></span><strong>{money(p.amountCents)}</strong></li>)}</ul>
            {selected.remainingCents > 0 && <button className="btn btn--primary" disabled={loading} onClick={() => { hideDetails(); setPaymentOpen(true); setPurchaseOpen(false); setPaymentAmount(formatAmount(selected.remainingCents)); setFormError(''); }}>Pagar fatura</button>}
            {paymentOpen && selected.remainingCents > 0 && <form className="stack credit-form" onSubmit={e => submitPayment(e, selected)}>
              <h3>Quanto deseja pagar?</h3><label className="field"><span className="field__label">Valor do pagamento</span><input inputMode="decimal" value={paymentAmount} onChange={e => setPaymentAmount(e.target.value)} /></label>
              <button className="btn btn--text" type="button" onClick={() => setPaymentAmount(formatAmount(selected.remainingCents))}>Pagar valor total</button>
              {formError && <p className="alert alert--error" role="alert">{formError}</p>}
              <button className="btn btn--primary" type="submit" disabled={loading}>Revisar pagamento</button>
            </form>}
          </>}
        </section>
      </>}
      <p className="hint center">Cartão de crédito virtual fictício. Não pode ser usado em lojas ou pagamentos reais.</p>
    </>}
  </main>;
}
