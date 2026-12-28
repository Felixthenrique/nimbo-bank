import { useState } from 'react';
import type { Transaction } from '../api';
import { formatDateTime, isCredit, shortId, transactionLabel } from '../format';
import { formatBRL } from '../money';
import { formatPixKey, keyTypeLabel } from '../pix';
import { Mascot } from './Cloud';
import { Icon } from './Icon';
import { TopBar } from './TopBar';

interface Props {
  transaction: Transaction;
  onBack: () => void;
}

/** O comprovante usa exclusivamente os dados do lançamento já confirmado pelo servidor. */
export function TransactionReceipt({ transaction: tx, onBack }: Props) {
  const [feedback, setFeedback] = useState('');
  const title = transactionLabel(tx);
  const party = tx.counterpartyName ?? (tx.counterpartyAccountId ? shortId(tx.counterpartyAccountId) : null);
  const rows = [
    { label: 'Operação', value: title },
    ...(party ? [{ label: isCredit(tx) ? 'De' : 'Para', value: party }] : []),
    ...(tx.pixKey && tx.pixKeyType
      ? [{ label: keyTypeLabel[tx.pixKeyType], value: formatPixKey(tx.pixKeyType, tx.pixKey) }]
      : []),
    ...(tx.description ? [{ label: 'Descrição', value: tx.description }] : []),
    { label: 'Data e hora', value: formatDateTime(tx.timestamp) },
    { label: 'Identificador', value: tx.transactionId },
  ];

  async function copy() {
    try {
      await navigator.clipboard.writeText([
        'Nimbo | Comprovante simulado',
        `Valor: ${formatBRL(tx.amountCents)}`,
        ...rows.map(({ label, value }) => `${label}: ${value}`),
      ].join('\n'));
      setFeedback('Comprovante copiado.');
    } catch { setFeedback('Não foi possível copiar. Os dados continuam disponíveis nesta tela.'); }
  }

  return (
    <main className="screen receipt-screen">
      <TopBar title="Comprovante" onBack={onBack} />
      <section className="card receipt-card">
        <div className="receipt-hero">
          <Mascot mood="happy" size={72} />
          <span className="small muted">Operação concluída</span>
          <h2>{title}</h2>
          <strong className="receipt-amount">{formatBRL(tx.amountCents)}</strong>
        </div>
        <dl className="details">
          {rows.map(({ label, value }) => (
            <div key={label}>
              <dt>{label}</dt>
              <dd className={label === 'Identificador' ? 'mono small' : undefined}>{value}</dd>
            </div>
          ))}
        </dl>
      </section>
      <button className="btn btn--primary" onClick={() => void copy()}>
        <Icon name="copy" size={18} /> Copiar comprovante
      </button>
      {feedback && <p role="status" className="hint center">{feedback}</p>}
      <p className="hint center">Comprovante de uma operação fictícia no simulador Nimbo.</p>
    </main>
  );
}
