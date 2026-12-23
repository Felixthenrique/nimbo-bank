import type { Transaction } from '../api';
import { formatBRL } from '../money';
import { formatDay, formatTime, isCredit, shortId, typeLabel } from '../format';
import { Icon } from './Icon';

function Row({ t }: { t: Transaction }) {
  const credit = isCredit(t);
  const party = t.counterpartyAccountId;
  return (
    <li className="tx">
      <span className={`tx__icon ${credit ? 'tx__icon--in' : ''}`}>
        <Icon name={t.type.startsWith('TRANSFER') ? 'transfer' : credit ? 'deposit' : 'withdraw'} size={18} />
      </span>
      <span className="tx__main">
        <span className="tx__title">{typeLabel[t.type]}</span>
        <span className="tx__meta">
          {formatTime(t.timestamp)}
          {party && ` · ${t.type === 'TRANSFER_OUT' ? 'para' : 'de'} ${shortId(party)}`}
        </span>
      </span>
      <span className="tx__values">
        <span className={`tx__amount ${credit ? 'tx__amount--in' : ''}`}>
          {credit ? '+' : '−'} {formatBRL(t.amountCents)}
        </span>
        <span className="tx__meta">Saldo {formatBRL(t.balanceAfterCents)}</span>
      </span>
    </li>
  );
}

/** Lista do mais recente para o mais antigo, agrupada por dia. */
export function TransactionList({ items }: { items: Transaction[] }) {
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
              <Row key={`${t.transactionId}-${t.type}`} t={t} />
            ))}
          </ul>
        </section>
      ))}
    </div>
  );
}
