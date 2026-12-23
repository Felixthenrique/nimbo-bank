import { useState } from 'react';
import type { ApiError, Statement } from '../api';
import { CloudMark, HiddenBalance, Logo, Mascot } from '../components/Cloud';
import { Avatar } from '../components/Avatar';
import { Icon, type IconName } from '../components/Icon';
import { TransactionList } from '../components/TransactionList';
import { formatBRL } from '../money';
import { shortId } from '../format';
import { balanceHidden, saveBalanceHidden, savedProfile } from '../storage';

export type HomeTarget = 'pix' | 'transfer' | 'deposit' | 'statement';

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
  { target: 'deposit', label: 'Crédito de teste', icon: 'deposit' },
  { target: 'statement', label: 'Extrato', icon: 'statement' },
];

// Só vitrine: nenhum destes recursos existe no simulador.
const upcoming: { title: string; text: string; icon: IconName }[] = [
  { title: 'Cartão de crédito', text: 'Um cartão de teste para simular compras.', icon: 'card' },
  { title: 'Nimbo Reserva', text: 'Separar parte do saldo para objetivos.', icon: 'reserve' },
  { title: 'Empréstimo', text: 'Simulações de crédito com valores fictícios.', icon: 'loan' },
];

const RECENT = 4;

export function Home({ accountId, statement, error, loading, updatedAt, onRefresh, onNavigate, onProfile }: Props) {
  const [copied, setCopied] = useState(false);
  const [hidden, setHidden] = useState(balanceHidden);

  async function copyId() {
    try {
      await navigator.clipboard.writeText(accountId);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      /* sem permissão de área de transferência: o ID continua visível na tela */
    }
  }

  function toggleHidden() {
    saveBalanceHidden(!hidden);
    setHidden(!hidden);
  }

  const recent = statement?.transactions.slice(-RECENT) ?? [];
  const profile = savedProfile(accountId);
  const firstName = (profile.nickname || statement?.holderName)?.split(' ')[0];
  const time = updatedAt?.toLocaleTimeString('pt-BR', { timeStyle: 'short' });

  return (
    <main className="screen home">
      <header className="topbar home__bar">
        <span className="topbar__brand">
          <Logo size={30} />
          <span className="brand-name">Nimbo</span>
        </span>
        <button className="profile-avatar" onClick={onProfile} aria-label="Abrir perfil">
          <Avatar photo={profile.avatar} />
        </button>
      </header>

      <div className="greeting">
        <h1>{firstName ? `Olá, ${firstName}` : 'Olá'}</h1>
        <p className="muted small">
          {statement?.holderName ? `${statement.holderName} · conta de teste` : 'Conta de teste'}
        </p>
      </div>

      <section className="balance" aria-labelledby="balance-label" aria-busy={loading}>
        <CloudMark className="balance__cloud" />
        <div className="balance__head">
          <span id="balance-label" className="balance__label">
            Saldo disponível
          </span>
          <button
            className="icon-btn"
            onClick={toggleHidden}
            aria-pressed={hidden}
            aria-label={hidden ? 'Mostrar saldo' : 'Ocultar saldo'}
          >
            <Icon name={hidden ? 'show' : 'hide'} size={20} />
          </button>
        </div>
        <strong className="balance__value" aria-live="polite">
          {!statement ? (
            <span className="skeleton" aria-label="Carregando saldo" />
          ) : hidden ? (
            <HiddenBalance />
          ) : (
            formatBRL(statement.balanceCents)
          )}
        </strong>
        <div className="balance__foot">
          <button className="id-chip" onClick={copyId} title={accountId} aria-label={`Copiar ID da conta ${accountId}`}>
            <Icon name={copied ? 'check' : 'copy'} size={14} />
            {copied ? 'ID copiado' : `ID ${shortId(accountId)}`}
          </button>
          <span className="balance__time">
            {time && (
              <>
                <span className="wide-only">Atualizado às </span>
                {time}
              </>
            )}
          </span>
          <button
            className={`icon-btn ${loading ? 'is-spinning' : ''}`}
            onClick={onRefresh}
            disabled={loading}
            aria-label="Atualizar saldo"
          >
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
        </div>
        {statement && recent.length === 0 && (
          <div className="empty empty--inline">
            <Mascot mood="calm" size={56} />
            <div>
              <p>Nenhuma movimentação ainda.</p>
              <button className="btn btn--text" onClick={() => onNavigate('deposit')}>
                Adicionar crédito de teste
              </button>
            </div>
          </div>
        )}
        {recent.length > 0 && (
          <>
            <TransactionList items={recent} />
            <div className="card__more">
              <button className="btn btn--text" onClick={() => onNavigate('statement')}>
                Ver extrato completo
              </button>
            </div>
          </>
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
                <span className="small muted">{u.text}</span>
              </span>
            </li>
          ))}
        </ul>
        <p className="hint">Ainda não disponíveis no simulador: nada pode ser contratado.</p>
      </section>
    </main>
  );
}
