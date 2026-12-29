import { useState } from 'react';
import type { ApiError, Statement, Transaction } from '../api';
import { Mascot } from '../components/Cloud';
import { BrandBar } from '../components/BrandBar';
import { BalanceCard } from '../components/BalanceCard';
import { TransactionReceipt } from '../components/TransactionReceipt';
import { Icon, type IconName } from '../components/Icon';
import { TransactionList } from '../components/TransactionList';
import { balanceHidden, saveBalanceHidden, savedProfile } from '../storage';

export type HomeTarget = 'pix' | 'transfer' | 'receive' | 'statement';

interface Props {
  accountId: string;
  statement: Statement | null;
  error: ApiError | null;
  loading: boolean;
  updatedAt: Date | null;
  onRefresh: () => void;
  onNavigate: (target: HomeTarget) => void;
  onProfile: () => void;
}

// O saque não aparece na interface: sem dinheiro físico, ele não faz sentido aqui.
// A regra continua no backend (POST /accounts/{id}/withdrawals).
const actions: { target: HomeTarget; label: string; icon: IconName }[] = [
  { target: 'pix', label: 'Pix', icon: 'pix' },
  { target: 'transfer', label: 'Transferir', icon: 'send' },
  { target: 'receive', label: 'Receber', icon: 'receive' },
];

// Só vitrine: nenhum destes recursos existe no simulador.
const upcoming: { title: string; icon: IconName }[] = [
  { title: 'Cartão de crédito', icon: 'card' },
  { title: 'Nimbo Reserva', icon: 'reserve' },
  { title: 'Empréstimo', icon: 'loan' },
];

const RECENT = 4;

export function Home({ accountId, statement, error, loading, updatedAt, onRefresh, onNavigate, onProfile }: Props) {
  const [receipt, setReceipt] = useState<Transaction | null>(null);
  const [hidden, setHidden] = useState(balanceHidden);

  function toggleHidden() {
    saveBalanceHidden(!hidden);
    setHidden(!hidden);
  }

  const recent = statement?.transactions.slice(-RECENT) ?? [];
  const profile = savedProfile(accountId);
  const firstName = (profile.nickname || statement?.holderName)?.split(' ')[0];
  if (receipt) return <TransactionReceipt transaction={receipt} onBack={() => setReceipt(null)} />;

  return (
    <main className="screen home">
      <BrandBar accountId={accountId} onProfile={onProfile} />

      <div className="greeting">
        <h1>{firstName ? `Olá, ${firstName}` : 'Olá'}</h1>
        <span className="demo-pill">Conta de teste</span>
      </div>

      <BalanceCard cents={statement?.balanceCents} hidden={hidden} onToggle={toggleHidden}
        loading={loading} updatedAt={updatedAt} onRefresh={onRefresh} />

      {error && (
        <p className="alert alert--error" role="alert">
          Não foi possível carregar o saldo. {error.message}
        </p>
      )}

      <nav className="actions" aria-label="Operações">
        {actions.map((a) => (
          <button key={a.target} className="action" onClick={() => onNavigate(a.target)} disabled={!statement}>
            <span className="action__icon">
              <Icon name={a.icon} />
            </span>
            {a.label}
          </button>
        ))}
      </nav>

      <section className="card" aria-labelledby="recent-title">
        <div className="section-head">
          <h2 id="recent-title">Últimas movimentações</h2>
          {recent.length > 0 && <button className="btn btn--text text-link" onClick={() => onNavigate('statement')}>Ver extrato</button>}
        </div>
        {statement && recent.length === 0 && (
          <div className="empty empty--inline">
            <Mascot mood="calm" size={56} />
            <div>
              <p>Nenhuma movimentação ainda.</p>
              <button className="btn btn--text" onClick={() => onNavigate('receive')}>
                Receber Pix
              </button>
            </div>
          </div>
        )}
        {recent.length > 0 && (
          <TransactionList items={recent} onSelect={setReceipt} />
        )}
      </section>

      <section className="card upcoming" aria-labelledby="upcoming-title">
        <div className="section-head">
          <h2 id="upcoming-title">Próximos recursos</h2>
        </div>
        <ul>
          {upcoming.map((u) => (
            <li key={u.title} className="upcoming__item">
              <span className="upcoming__icon">
                <Icon name={u.icon} size={20} />
              </span>
              <span className="upcoming__main">
                <span className="upcoming__top">
                  <span className="upcoming__title">{u.title}</span>
                  <span className="badge">Em breve</span>
                </span>
              </span>
            </li>
          ))}
        </ul>
      </section>
    </main>
  );
}
