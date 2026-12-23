import { formatAmount, formatBRL, parseBRL } from '../money';

const QUICK_AMOUNTS = [2000, 5000, 10000];

/** Campo de valor em reais com atalhos de valores comuns. Travado quando o valor vem de um código. */
export function AmountField({
  value,
  onChange,
  error,
  locked = false,
}: {
  value: string;
  onChange: (text: string) => void;
  error: string | null;
  locked?: boolean;
}) {
  const cents = parseBRL(value);
  return (
    <>
      <label className="field">
        <span className="field__label">Valor</span>
        <span className={`money-input ${error ? 'is-invalid' : ''} ${locked ? 'is-locked' : ''}`}>
          <span className="money-input__prefix">R$</span>
          <input
            value={value}
            onChange={(e) => onChange(e.target.value)}
            onBlur={() => !locked && cents !== null && onChange(formatAmount(cents))}
            readOnly={locked}
            inputMode="decimal"
            placeholder="0,00"
            autoComplete="off"
            autoFocus={!locked}
            aria-invalid={!!error}
            aria-describedby="amount-error"
          />
        </span>
        {locked && !error ? (
          <span id="amount-error" className="hint">
            Valor definido por quem gerou o código.
          </span>
        ) : (
          <span id="amount-error" className="field__error" role="alert">
            {error}
          </span>
        )}
      </label>

      {!locked && (
        <div className="quick">
          {QUICK_AMOUNTS.map((v) => (
            <button key={v} type="button" className="chip chip--light" onClick={() => onChange(formatAmount(v))}>
              {formatBRL(v)}
            </button>
          ))}
        </div>
      )}
    </>
  );
}
