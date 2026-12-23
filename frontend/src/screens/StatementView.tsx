import type { ApiError, Statement } from '../api';
import { Mascot } from '../components/Cloud';
import { Icon } from '../components/Icon';
import { TransactionList } from '../components/TransactionList';
import { formatBRL } from '../money';

interface Props {
  statement: Statement | null;
  error: ApiError | null;
  loading: boolean;
  onRefresh: () => void;
  onBack: () => void;
}

export function StatementView({ statement, error, loading, onRefresh, onBack }: Props) {
  return (
    <main className="screen">
      <header className="topbar">
        <button className="icon-btn" onClick={onBack} aria-label="Voltar">
          <Icon name="back" />
        </button>
        <h1 className="topbar__title">Extrato</h1>
        <button className="icon-btn" onClick={onRefresh} disabled={loading} aria-label="Atualizar extrato">
          <Icon name="refresh" size={20} />
        </button>
      </header>

      {statement && (
        <section className="summary">
          <span className="muted">Saldo atual</span>
          <strong>{formatBRL(statement.balanceCents)}</strong>
          <span className="hint">
            {statement.transactions.length} {statement.transactions.length === 1 ? 'lançamento' : 'lançamentos'}
          </span>
        </section>
      )}

      {error && (
        <p className="alert alert--error" role="alert">
          Não foi possível carregar o extrato. {error.message}
        </p>
      )}

      {!statement && !error && (
        <div className="empty">
          <Mascot mood="busy" size={72} />
          <p>Carregando extrato…</p>
        </div>
      )}

      {statement && statement.transactions.length === 0 && (
        <div className="empty">
          <Mascot mood="calm" size={80} />
          <p>Seu extrato está vazio. As operações aparecem aqui assim que forem concluídas.</p>
        </div>
      )}

      {statement && statement.transactions.length > 0 && (
        <section className="card">
          <TransactionList items={statement.transactions} />
        </section>
      )}
    </main>
  );
}
