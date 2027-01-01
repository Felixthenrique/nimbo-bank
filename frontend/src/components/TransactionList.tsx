import type { Transaction } from "../api";
import { formatBRL } from "../money";
import {
  formatDay,
  formatTime,
  isCredit,
  shortId,
  transactionLabel,
} from "../format";
import { Icon } from "./Icon";

function Row({
  t,
  onSelect,
}: {
  t: Transaction;
  onSelect?: (t: Transaction) => void;
}) {
  const credit = isCredit(t);
  // Transferências antigas, feitas sem nome, mostram um trecho do ID como antes.
  const party =
    t.counterpartyName ??
    (t.counterpartyAccountId && shortId(t.counterpartyAccountId));
  const content = (
    <>
      <span className={`tx__icon ${credit ? "tx__icon--in" : ""}`}>
        <Icon
          name={
            t.type.startsWith("TRANSFER")
              ? "pix"
              : t.type.startsWith("CARD_")
                ? "card"
                : t.type.startsWith("LOAN_")
                  ? "loan"
                  : t.type.startsWith("RESERVE_")
                    ? "reserve"
                    : credit
                      ? "deposit"
                      : "withdraw"
          }
          size={18}
        />
      </span>
      <span className="tx__main">
        <span className="tx__title">{transactionLabel(t)}</span>
        <span className="tx__meta">
          {formatTime(t.timestamp)}
          {party && ` · ${t.type === "TRANSFER_OUT" ? "para" : "de"} ${party}`}
        </span>
        {t.description && (
          <span className="tx__meta tx__desc">{t.description}</span>
        )}
      </span>
      <span className="tx__values">
        <span className={`tx__amount ${credit ? "tx__amount--in" : ""}`}>
          {credit ? "+" : "−"} {formatBRL(t.amountCents)}
        </span>
      </span>
    </>
  );
  return (
    <li className="tx">
      {onSelect ? (
        <button
          type="button"
          className="tx__open"
          onClick={() => onSelect(t)}
          aria-label={`Abrir comprovante: ${transactionLabel(t)} ${formatBRL(t.amountCents)}, ${formatTime(t.timestamp)}`}
        >
          {content}
          <Icon name="next" size={16} />
        </button>
      ) : (
        content
      )}
    </li>
  );
}

/** Lista do mais recente para o mais antigo, agrupada por dia. */
export function TransactionList({
  items,
  onSelect,
}: {
  items: Transaction[];
  onSelect?: (t: Transaction) => void;
}) {
  const newestFirst = [...items].reverse();
  const groups: { day: string; items: Transaction[] }[] = [];
  for (const t of newestFirst) {
    const day = formatDay(t.timestamp);
    const last = groups.at(-1);
    if (last?.day === day) last.items.push(t);
    else groups.push({ day, items: [t] });
  }

  return (
    <div className="tx-groups">
      {groups.map((g) => (
        <section key={g.day}>
          <h3 className="tx-day">{g.day}</h3>
          <ul className="tx-list">
            {g.items.map((t) => (
              <Row
                key={`${t.transactionId}-${t.type}`}
                t={t}
                onSelect={onSelect}
              />
            ))}
          </ul>
        </section>
      ))}
    </div>
  );
}
