import { formatAmount, formatBRL, parseBRL } from '../money';

const QUICK_AMOUNTS = [2000, 5000, 10000];

/** Campo de valor em reais com atalhos de valores comuns. */
export function AmountField({
  value,
  onChange,
  error,
}: {
  value: string;
  onChange: (text: string) => void;
  error: string | null;
}) {
  const cents = parseBRL(value);
  return (
    <>
      <label className="field">
        <span className="field__label">Valor</span>
        <span className={`money-input ${error ? 'is-invalid' : ''}`}>
          <span className="money-input__prefix">R$</span>
          <input
            value={value}
            onChange={(e) => onChange(e.target.value)}
            onBlur={() => cents !== null && onChange(formatAmount(cents))}
            inputMode="decimal"
            placeholder="0,00"
            autoComplete="off"
            autoFocus
            aria-invalid={!!error}
            aria-describedby="amount-error"
          />
        </span>
        <span id="amount-error" className="field__error" role="alert">
          {error}
        </span>
      </label>

      <div className="quick">
        {QUICK_AMOUNTS.map((v) => (
          <button key={v} type="button" className="chip chip--light" onClick={() => onChange(formatAmount(v))}>
            {formatBRL(v)}
          </button>
        ))}
      </div>
    </>
  );
}
