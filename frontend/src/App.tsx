import { useEffect, useState, type ReactNode } from 'react';
import type { ExitTo } from './components/Result';
import { Home } from './screens/Home';
import { BottomNav, type MainTab } from './components/BottomNav';
import { Menu } from './screens/Menu';
import { Profile } from './screens/Profile';
import { Deposit } from './screens/Deposit';
import { PixHub } from './screens/PixHub';
import { PixKeys } from './screens/PixKeys';
import { PixPaste } from './screens/PixPaste';
import { PixReceive } from './screens/PixReceive';
import { PixScan } from './screens/PixScan';
import { PixTransfer } from './screens/PixTransfer';
import { Security } from './screens/Security';
import { StatementView } from './screens/StatementView';
import { Welcome } from './screens/Welcome';
import type { PixCode } from './pixCode';
import { saveAccount, type PixContact } from './storage';
import { useStatement } from './useStatement';

export type View =
  | 'home'
  | 'statement'
  | 'deposit'
  | 'pix'
  | 'transfer'
  | 'keys'
  | 'scan'
  | 'paste'
  | 'receive'
  | 'menu'
  | 'profile'
  | 'security';

type TransferStart = { contact: PixContact } | { code: PixCode } | undefined;

export function App() {
  // Sempre começa na tela de entrada: o usuário escolhe usar a conta de teste.
  const [accountId, setAccountId] = useState<string | null>(null);
  // Pilha de telas: o voltar sempre leva à tela de onde o usuário veio.
  const [stack, setStack] = useState<View[]>(['home']);
  const [transferStart, setTransferStart] = useState<TransferStart>(undefined);
  // Muda a cada nova transferência para montar o fluxo do zero.
  const [transferRun, setTransferRun] = useState(0);
  const [notice, setNotice] = useState<string | null>(null);
  const { statement, error, loading, updatedAt, refresh } = useStatement(accountId);
  const view = stack[stack.length - 1];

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

  const open = (next: View) => setStack((s) => [...s, next]);
  const back = () => setStack((s) => (s.length > 1 ? s.slice(0, -1) : s));
  const exit = (to: ExitTo) => setStack(to === 'home' ? ['home'] : ['home', 'statement']);

  // Os atalhos principais não acumulam telas na pilha.
  function navigateTab(tab: MainTab) {
    setStack(tab === 'home' ? ['home'] : ['home', tab]);
  }

  function leaveAccount() {
    setAccountId(null);
    setNotice(null);
  }

  function logout() {
    saveAccount(null);
    leaveAccount();
  }

  function mainPage(content: ReactNode, active: MainTab) {
    return <div className="app-shell">{content}<BottomNav active={active} onNavigate={navigateTab} /></div>;
  }

  function startTransfer(start?: TransferStart) {
    setTransferStart(start);
    setTransferRun((n) => n + 1);
    open('transfer');
  }

  function enter(id: string, message?: string) {
    saveAccount(id);
    setNotice(message ?? null);
    setAccountId(id);
    setStack(['home']);
  }

  if (!accountId) return <Welcome notice={notice} onEnter={enter} />;

  switch (view) {
    case 'statement':
      return mainPage(<StatementView statement={statement} error={error} loading={loading} onRefresh={refresh} onBack={back} />, 'statement');
    case 'pix':
      return mainPage(
        <PixHub
          balanceCents={statement?.balanceCents}
          onBack={back}
          onOpen={open}
          onPickContact={(contact) => startTransfer({ contact })}
          onNewTransfer={() => startTransfer()}
        />, 'pix'
      );
    case 'menu':
      return mainPage(<Menu onBack={back} onOpen={open} />, 'menu');
    case 'profile':
      return (
        <Profile
          accountId={accountId}
          holderName={statement?.holderName}
          onBack={back}
          onSwitch={leaveAccount}
          onLogout={logout}
          onSecurity={() => open('security')}
        />
      );
    case 'security':
      return <Security accountId={accountId} onBack={back} />;
    case 'keys':
      return <PixKeys accountId={accountId} onBack={back} />;
    case 'scan':
      return <PixScan onBack={back} onCode={(code) => startTransfer({ code })} onPaste={() => open('paste')} />;
    case 'paste':
      return <PixPaste onBack={back} onCode={(code) => startTransfer({ code })} />;
    case 'receive':
      return <PixReceive accountId={accountId} onBack={back} />;
  }

  if (view === 'deposit' && statement) {
    return <Deposit accountId={accountId} balanceCents={statement.balanceCents} onSettled={refresh} onExit={exit} />;
  }

  if (view === 'transfer' && statement) {
    return (
      <PixTransfer
        key={transferRun}
        accountId={accountId}
        balanceCents={statement.balanceCents}
        onSettled={refresh}
        onExit={exit}
        onBack={back}
        start={transferStart}
      />
    );
  }

  return mainPage(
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
        onNavigate={(target) => (target === 'transfer' ? startTransfer() : open(target))}
        onProfile={() => open('profile')}
      />
    </>, 'home'
  );
}
