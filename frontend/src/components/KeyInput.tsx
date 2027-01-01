import { detectKeyType, keyTypeLabel, type PixKeyType } from "../pix";

/** Tipo confirmado pelo usuário; só vale enquanto a entrada continua ambígua (CPF ou celular). */
export function confirmedType(
  text: string,
  chosen: PixKeyType | null,
): PixKeyType | undefined {
  return detectKeyType(text).length > 1 && chosen ? chosen : undefined;
}

/** Campo de chave Pix que mostra o tipo identificado e pede confirmação quando há dúvida. */
export function KeyInput({
  label,
  value,
  onChange,
  chosenType,
  onChooseType,
  error,
  placeholder = "E-mail, CPF, celular ou chave aleatória",
}: {
  label: string;
  value: string;
  onChange: (text: string) => void;
  chosenType: PixKeyType | null;
  onChooseType: (type: PixKeyType) => void;
  error: string | null;
  placeholder?: string;
}) {
  const types = detectKeyType(value);
  return (
    <div className="field">
      <label className="field">
        <span className="field__label">{label}</span>
        <input
          className={`input ${error ? "is-invalid" : ""}`}
          value={value}
          onChange={(e) => onChange(e.target.value)}
          placeholder={placeholder}
          autoComplete="off"
          autoCapitalize="none"
          spellCheck={false}
          aria-invalid={!!error}
          aria-describedby="key-hint key-error"
        />
      </label>
      <span id="key-hint" className="hint" aria-live="polite">
        {types.length === 1 && `Tipo identificado: ${keyTypeLabel[types[0]]}`}
      </span>
      {types.length > 1 && (
        <div
          className="key-choice"
          role="radiogroup"
          aria-label="Tipo da chave"
        >
          <span className="hint">
            Esses 11 dígitos podem ser CPF ou celular. Qual é?
          </span>
          <div className="quick">
            {types.map((type) => (
              <button
                key={type}
                type="button"
                role="radio"
                aria-checked={chosenType === type}
                className={`chip chip--light ${chosenType === type ? "is-selected" : ""}`}
                onClick={() => onChooseType(type)}
              >
                {keyTypeLabel[type]}
              </button>
            ))}
          </div>
        </div>
      )}
      <span id="key-error" className="field__error" role="alert">
        {error}
      </span>
    </div>
  );
}
