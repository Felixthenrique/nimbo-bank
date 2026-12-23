import { useState } from 'react';
import type { ApiError, Statement } from '../api';
import { Logo, Mascot } from '../components/Cloud';
import { Icon, type IconName } from '../components/Icon';
import { TransactionList } from '../components/TransactionList';
import { formatBRL } from '../money';
import { shortId } from '../format';
import type { View } from '../App';

interface Props {
  accountId: string;
  statement: Statement | null;
  error: ApiError | null;
  loading: boolean;
  updatedAt: Date | null;
  onRefresh: () => void;
  onNavigate: (view: View) => void;
  onLeave: () => void;
}

const actions: { view: View; label: string; icon: IconName }[] = [
  { view: 'deposit', label: 'Depositar', icon: 'deposit' },
  { view: 'withdraw', label: 'Sacar', icon: 'withdraw' },
  { view: 'transfer', label: 'Transferir', icon: 'transfer' },
  { view: 'statement', label: 'Extrato', icon: 'statement' },
];

const RECENT = 4;

export function Home({ accountId, statement, error, loading, updatedAt, onRefresh, onNavigate, onLeave }: Props) {
  const [copied, setCopied] = useState(false);

  async function copyId() {
    try {
      await navigator.clipboard.writeText(accountId);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      /* sem permissão de área de transferência: o ID continua visível na tela */
    }
  }

  const recent = statement?.transactions.slice(-RECENT) ?? [];

  return (
    <main className="screen">
      <header className="topbar">
        <span className="topbar__brand">
          <Logo size={30} />
          <span className="brand-name">Nimbo</span>
        </span>
        <button className="btn btn--text" onClick={onLeave}>
          Trocar conta
        </button>
      </header>

      <section className="balance-card" aria-live="polite">
        <div className="balance-card__top">
          <span>Conta de teste</span>
          <button className="chip" onClick={copyId} title={accountId}>
            {copied ? <Icon name="check" size={14} /> : <Icon name="copy" size={14} />}
            {copied ? 'ID copiado' : shortId(accountId)}
          </button>
        </div>
        <span className="balance-card__label">Saldo disponível</span>
        <strong className="balance-card__value">
          {statement ? formatBRL(statement.balanceCents) : <span className="skeleton" />}
        </strong>
        <div className="balance-card__foot">
          <span>
            {loading
              ? 'Atualizando…'
              : updatedAt && `Atualizado às ${updatedAt.toLocaleTimeString('pt-BR', { timeStyle: 'short' })}`}
          </span>
          <button className="icon-btn" onClick={onRefresh} disabled={loading} aria-label="Atualizar saldo">
            <Icon name="refresh" size={18} />
          </button>
        </div>
      </section>

      {error && (
        <p className="alert alert--error" role="alert">
          Não foi possível carregar o saldo. {error.message}
        </p>
      )}

      <nav className="actions" aria-label="Operações">
        {actions.map((a) => (
          <button key={a.view} className="action" onClick={() => onNavigate(a.view)} disabled={!statement}>
            <span className="action__icon">
              <Icon name={a.icon} />
            </span>
            {a.label}
          </button>
        ))}
      </nav>

      <section className="card">
        <div className="section-head">
          <h2>Últimas movimentações</h2>
          {recent.length > 0 && (
            <button className="btn btn--text" onClick={() => onNavigate('statement')}>
              Ver extrato
            </button>
          )}
        </div>
        {statement && recent.length === 0 && (
          <div className="empty">
            <Mascot mood="calm" size={72} />
            <p>Nenhuma movimentação ainda. Faça um depósito de teste para começar.</p>
          </div>
        )}
        {recent.length > 0 && <TransactionList items={recent} />}
      </section>
    </main>
  );
}
