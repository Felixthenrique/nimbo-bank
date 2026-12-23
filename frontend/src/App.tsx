import { useEffect, useState } from 'react';
import { Home } from './screens/Home';
import { Deposit } from './screens/Deposit';
import { PixKeys } from './screens/PixKeys';
import { PixTransfer } from './screens/PixTransfer';
import { StatementView } from './screens/StatementView';
import { Welcome } from './screens/Welcome';
import { saveAccount } from './storage';
import { useStatement } from './useStatement';

export type View = 'home' | 'statement' | 'deposit' | 'transfer' | 'keys';

export function App() {
  // Sempre começa na tela de entrada: o usuário escolhe usar a conta de teste.
  const [accountId, setAccountId] = useState<string | null>(null);
  const [view, setView] = useState<View>('home');
  const [notice, setNotice] = useState<string | null>(null);
  const { statement, error, loading, updatedAt, refresh } = useStatement(accountId);

  // A API perde as contas ao reiniciar; nesse caso voltamos à entrada explicando o motivo.
  useEffect(() => {
    if (error?.kind !== 'not_found') return;
    saveAccount(null);
    setAccountId(null);
    setNotice(
      'Sua conta de teste não existe mais no servidor. A API guarda os dados em memória e os perde ao reiniciar.',
    );
  }, [error]);

  useEffect(() => {
    window.scrollTo(0, 0);
  }, [view, accountId]);

  function enter(id: string, message?: string) {
    saveAccount(id);
    setNotice(message ?? null);
    setAccountId(id);
    setView('home');
  }

  if (!accountId) return <Welcome notice={notice} onEnter={enter} />;

  if (view === 'statement') {
    return (
      <StatementView
        statement={statement}
        error={error}
        loading={loading}
        onRefresh={refresh}
        onBack={() => setView('home')}
      />
    );
  }

  if (view === 'keys') return <PixKeys accountId={accountId} onBack={() => setView('home')} />;

  if (view === 'deposit' && statement) {
    return (
      <Deposit accountId={accountId} balanceCents={statement.balanceCents} onSettled={refresh} onExit={setView} />
    );
  }

  if (view === 'transfer' && statement) {
    return (
      <PixTransfer accountId={accountId} balanceCents={statement.balanceCents} onSettled={refresh} onExit={setView} />
    );
  }

  return (
    <>
      {notice && (
        <div className="toast" role="status">
          <span>{notice}</span>
          <button className="btn btn--text" onClick={() => setNotice(null)}>
            Ok
          </button>
        </div>
      )}
      <Home
        accountId={accountId}
        statement={statement}
        error={error}
        loading={loading}
        updatedAt={updatedAt}
        onRefresh={refresh}
        onNavigate={setView}
        onLeave={() => {
          setAccountId(null);
          setNotice(null);
        }}
      />
    </>
  );
}
