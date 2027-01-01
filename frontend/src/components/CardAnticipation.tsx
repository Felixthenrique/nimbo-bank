import { useRef, useState } from "react";
import {
  getAnticipationOptions,
  payAnticipation,
  quoteAnticipation,
  type AnticipationOptions,
  type AnticipationQuote,
} from "../api";
import { formatBRL } from "../money";
import { asApiError } from "../useStatement";
import { creditMonth, type CreditAction } from "./CreditFlow";
import { Dropdown } from "./Dropdown";
import { Icon } from "./Icon";

/** Quote future installments, farthest first; the server is the pricing source of truth. */
export function CardAnticipation({
  accountId,
  onReview,
  onSettled,
  disabled = false,
}: {
  accountId: string;
  onReview: (action: CreditAction) => void;
  onSettled: (message: string) => void;
  disabled?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [options, setOptions] = useState<AnticipationOptions | null>(null);
  const [count, setCount] = useState(1);
  const [quote, setQuote] = useState<AnticipationQuote | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const inFlight = useRef(false);

  async function load() {
    if (inFlight.current) return;
    inFlight.current = true;
    setOpen(true);
    setBusy(true);
    setError("");
    setOptions(null);
    setQuote(null);
    try {
      setOptions(await getAnticipationOptions(accountId));
      setCount(1);
    } catch (e) {
      setError(asApiError(e).message);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  async function simulate() {
    if (inFlight.current || !options || count > options.maxInstallments) return;
    inFlight.current = true;
    setBusy(true);
    setQuote(null);
    setError("");
    try {
      setQuote(await quoteAnticipation(accountId, count));
    } catch (e) {
      setError(asApiError(e).message);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  function review() {
    const selected = quote;
    if (!selected || inFlight.current || disabled) return;
    if (Date.parse(selected.expiresAt) <= Date.now()) {
      setQuote(null);
      setError("Simulação expirada. Calcule novamente.");
      return;
    }
    onReview({
      title: "Antecipar parcelas",
      label: "Confirmar antecipação",
      operation: {
        type: "CARD_ANTICIPATION",
        amountCents: selected.amountCents,
        toAccountId: selected.quoteId,
      },
      summary: (
        <section className="card stack">
          <h2>
            {selected.installments}{" "}
            {selected.installments === 1 ? "parcela" : "parcelas"}
          </h2>
          <AnticipationTotals quote={selected} />
          <p className="hint">
            O valor será debitado do saldo. As parcelas futuras serão quitadas e
            o limite liberado.
          </p>
        </section>
      ),
      run: async (token) => {
        const result = await payAnticipation(
          accountId,
          selected.quoteId,
          selected.amountCents,
          token,
        );
        onSettled(
          "Parcelas antecipadas! Você economizou " +
            formatBRL(result.discountCents) +
            ".",
        );
      },
    });
  }

  return (
    <section className="card stack">
      <div className="section-head">
        <h2>Antecipar parcelas</h2>
        <Icon name="card" size={20} />
      </div>
      {!open ? (
        <>
          <p className="muted">
            Pague da última parcela para a primeira e ganhe desconto à vista.
          </p>
          <button
            type="button"
            className="btn btn--secondary"
            onClick={() => void load()}
            disabled={disabled}
          >
            Simular antecipação
          </button>
        </>
      ) : (
        <>
          {error && (
            <p className="alert alert--error" role="alert">
              {error}
            </p>
          )}
          {busy && !options && (
            <p role="status" className="muted">
              Buscando parcelas futuras…
            </p>
          )}
          {options && options.maxInstallments > 0 && (
            <>
              <p className="muted">
                {options.discountRateBps / 100}% de desconto simulado por mês
                antecipado, a partir da última parcela.
              </p>
              <Dropdown
                label="Quantas parcelas deseja antecipar?"
                value={String(count)}
                disabled={busy}
                options={Array.from(
                  { length: options.maxInstallments },
                  (_, i) => ({
                    value: String(i + 1),
                    label: i === 0 ? "1 parcela" : i + 1 + " parcelas",
                  }),
                )}
                onChange={(value) => {
                  setCount(Number(value));
                  setQuote(null);
                  setError("");
                }}
              />
              {options.availableInstallments > options.maxInstallments && (
                <p className="hint">
                  Você pode antecipar até {options.maxInstallments} parcelas por
                  operação.
                </p>
              )}
              <button
                className="btn btn--primary"
                type="button"
                disabled={busy || disabled}
                onClick={() => void simulate()}
              >
                {busy ? "Calculando…" : "Calcular desconto"}
              </button>
            </>
          )}
          {options?.maxInstallments === 0 && (
            <p className="muted">
              Você não possui parcelas futuras para antecipar.
            </p>
          )}
          {!options && error && (
            <button
              type="button"
              className="btn btn--secondary"
              onClick={() => void load()}
              disabled={busy}
            >
              Tentar novamente
            </button>
          )}
          {quote && (
            <div
              className="credit-quote stack"
              aria-label="Resultado da antecipação"
            >
              <AnticipationTotals quote={quote} />
              <details className="credit-installments">
                <summary>Quais parcelas serão quitadas?</summary>
                <ul>
                  {quote.lines.map((line) => (
                    <li key={line.purchaseId + ":" + line.installmentNumber}>
                      <span>
                        <strong>{line.itemName || line.merchant}</strong>
                        <small>
                          Parcela {line.installmentNumber}/{line.installments} ·{" "}
                          {creditMonth(line.month)}
                        </small>
                      </span>
                      <span>
                        <strong>{formatBRL(line.amountCents)}</strong>
                        <small>Desconto {formatBRL(line.discountCents)}</small>
                      </span>
                    </li>
                  ))}
                </ul>
              </details>
              <p className="hint">Cotação válida por 10 minutos.</p>
              <button
                className="btn btn--primary"
                type="button"
                disabled={busy || disabled}
                onClick={review}
              >
                Antecipar com desconto
              </button>
            </div>
          )}
          <button
            className="btn btn--text"
            type="button"
            disabled={busy}
            onClick={() => {
              setOpen(false);
              setQuote(null);
            }}
          >
            Cancelar
          </button>
        </>
      )}
    </section>
  );
}

function AnticipationTotals({ quote }: { quote: AnticipationQuote }) {
  return (
    <>
      <span className="hint">Valor a pagar hoje</span>
      <strong className="credit-value">{formatBRL(quote.amountCents)}</strong>
      <dl className="details">
        <div>
          <dt>Total original</dt>
          <dd>{formatBRL(quote.nominalCents)}</dd>
        </div>
        <div>
          <dt>Desconto</dt>
          <dd>{formatBRL(quote.discountCents)}</dd>
        </div>
      </dl>
    </>
  );
}
