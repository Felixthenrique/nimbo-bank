import { useId } from "react";

export const PIN_LENGTH = 6;

/** Campo do PIN fictício: só dígitos, sempre mascarado, com indicador dos 6 dígitos. */
export function PinInput({
  label,
  value,
  onChange,
  error,
  autoFocus,
  disabled,
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  error?: string | null;
  autoFocus?: boolean;
  disabled?: boolean;
}) {
  const id = useId();
  return (
    <div className="field">
      <label className="field__label" htmlFor={id}>
        {label}
      </label>
      <div
        className={`pin-entry${error ? " is-invalid" : ""}${disabled ? " is-disabled" : ""}`}
      >
        <input
          id={id}
          className={`input pin-input ${error ? "is-invalid" : ""}`}
          type="password"
          inputMode="numeric"
          pattern="[0-9]*"
          // Não é senha de site: evita que o navegador ofereça salvar ou preencher.
          autoComplete="off"
          data-1p-ignore
          data-lpignore="true"
          maxLength={PIN_LENGTH}
          value={value}
          onChange={(e) =>
            onChange(e.target.value.replace(/\D/g, "").slice(0, PIN_LENGTH))
          }
          autoFocus={autoFocus}
          disabled={disabled}
          aria-invalid={error ? true : undefined}
          aria-describedby={`${id}-dots${error ? ` ${id}-error` : ""}`}
        />
        <span
          id={`${id}-dots`}
          className="pin-dots"
          aria-label={`${value.length} de ${PIN_LENGTH} dígitos`}
        >
          {Array.from({ length: PIN_LENGTH }, (_, i) => (
            <i
              key={i}
              className={i < value.length ? "is-filled" : undefined}
              aria-hidden="true"
            />
          ))}
        </span>
      </div>
      {error && (
        <span id={`${id}-error`} className="field__error" role="alert">
          {error}
        </span>
      )}
    </div>
  );
}

/** Mesmas regras do servidor; a validação final é sempre a da API. */
export function pinProblem(pin: string): string | null {
  if (!/^\d{6}$/.test(pin)) return "O PIN precisa ter exatamente 6 dígitos.";
  const steps = [...pin].slice(1).map((d, i) => Number(d) - Number(pin[i]));
  // As mesmas regras da API: blocos de dois ou três dígitos e três pares iguais.
  const repeatedTwo = pin.slice(0, 2).repeat(3) === pin;
  const repeatedThree = pin.slice(0, 3).repeat(2) === pin;
  const paired = pin[0] === pin[1] && pin[2] === pin[3] && pin[4] === pin[5];
  if (
    steps.every((s) => s === 0) ||
    steps.every((s) => s === 1) ||
    steps.every((s) => s === -1) ||
    repeatedTwo ||
    repeatedThree ||
    paired
  ) {
    return "Evite dígitos repetidos, sequências e padrões como 111111, 123456, 121212, 123123 e 112233.";
  }
  return null;
}
