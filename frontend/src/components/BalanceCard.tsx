import { useId } from "react";
import { CloudMark, HiddenBalance } from "./Cloud";
import { Icon } from "./Icon";
import { formatBRL } from "../money";

interface Props {
  label?: string;
  cents?: number;
  hidden: boolean;
  onToggle: () => void;
  updatedAt?: Date | null;
  loading?: boolean;
  onRefresh?: () => void;
  children?: React.ReactNode;
}

/** Superfície de saldo usada na Home, no extrato e em futuras telas. */
export function BalanceCard({
  label = "Saldo disponível",
  cents,
  hidden,
  onToggle,
  updatedAt,
  loading,
  onRefresh,
  children,
}: Props) {
  const id = useId();
  return (
    <section className="balance" aria-labelledby={id} aria-busy={loading}>
      <CloudMark className="balance__cloud" />
      <div className="balance__head">
        <span id={id} className="balance__label">
          {label}
        </span>
        <button
          className="icon-btn"
          onClick={onToggle}
          aria-pressed={hidden}
          aria-label={hidden ? "Mostrar saldo" : "Ocultar saldo"}
        >
          <Icon name={hidden ? "show" : "hide"} size={20} />
        </button>
      </div>
      <strong
        className={`balance__value${cents !== undefined && formatBRL(cents).length > 13 ? " balance__value--long" : ""}`}
        aria-live="polite"
      >
        {cents === undefined ? (
          <span className="skeleton" aria-label="Carregando saldo" />
        ) : hidden ? (
          <HiddenBalance />
        ) : (
          formatBRL(cents)
        )}
      </strong>
      {(updatedAt || onRefresh || children) && (
        <div className="balance__foot">
          {onRefresh && (
            <button
              className={`icon-btn ${loading ? "is-spinning" : ""}`}
              onClick={onRefresh}
              disabled={loading}
              aria-label="Atualizar saldo"
            >
              <Icon name="refresh" size={18} />
            </button>
          )}
          {updatedAt && (
            <span className="balance__time">
              Atualizado às{" "}
              <span>
                {updatedAt.toLocaleTimeString("pt-BR", { timeStyle: "short" })}
              </span>
            </span>
          )}
          {children}
        </div>
      )}
    </section>
  );
}
