import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { currentUser, logout, onSessionEnd, type SessionUser } from './api';
import { Mascot } from './components/Cloud';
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
import { clearLegacyAccess, type PixContact } from './storage';
import { asApiError, useStatement } from './useStatement';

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

const LEGACY_NOTICE =
  'Contas de teste abertas antes do login continuam guardadas no servidor, mas não dá para entrar nelas ' +
  'nem recuperá-las pelo ID. Crie uma conta de teste nova.';
const EXPIRED_NOTICE = 'Sua sessão terminou (saída, inatividade ou reinício do servidor). Entre de novo para continuar.';

export function App() {
  // undefined: ainda conferindo a sessão no servidor; null: ninguém logado.
  const [session, setSession] = useState<SessionUser | null | undefined>(undefined);
  // Pilha de telas: o voltar sempre leva à tela de onde o usuário veio.
  const [stack, setStack] = useState<View[]>(['home']);
  const [transferStart, setTransferStart] = useState<TransferStart>(undefined);
  // Muda a cada nova transferência para montar o fluxo do zero.
  const [transferRun, setTransferRun] = useState(0);
  const [notice, setNotice] = useState<string | null>(null);
  const [bootError, setBootError] = useState<string | null>(null);
  const [endingSession, setEndingSession] = useState<'pending' | 'failed' | null>(null);
  const accountId = session?.accountId ?? null;
  const { statement, error, loading, updatedAt, refresh } = useStatement(accountId);
  const view = stack[stack.length - 1];

  // Ao abrir, a sessão vem do cookie HttpOnly (conferido em /auth/me). O ID que a versão antiga
  // guardava no localStorage é apagado: ele nunca dá acesso.
  const restore = useCallback(async () => {
    setBootError(null);
    const hadLegacyAccount = clearLegacyAccess();
    try {
      setSession(await currentUser());
    } catch (e) {
      const err = asApiError(e);
      if (err.kind === 'unauthenticated') {
        setSession(null);
        if (hadLegacyAccount) setNotice(LEGACY_NOTICE);
      } else {
        setBootError(err.message);
      }
    }
  }, []);

  useEffect(() => {
    void restore();
  }, [restore]);

  // Sessão expirada (ou encerrada em outra aba): fecha tudo e volta ao login sem dados da conta.
  const signedIn = useRef(false);
  signedIn.current = Boolean(session);
  useEffect(
    () =>
      onSessionEnd(() => {
        // Na abertura (session ainda undefined) o 401 só significa "ninguém logado".
        if (!signedIn.current) return;
        signedIn.current = false;
        setSession(null);
        setStack(['home']);
        setNotice(EXPIRED_NOTICE);
      }),
    [],
  );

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

  // Esconde os dados imediatamente, mas libera um novo login só após o servidor encerrar a sessão.
  // Assim um logout lento não pode invalidar a sessão recém-aberta de outra conta.
  async function endSession(message: string | null) {
    signedIn.current = false;
    setEndingSession('pending');
    setSession(null);
    setStack(['home']);
    setNotice(message);
    try {
      await logout();
      setEndingSession(null);
    } catch {
      setEndingSession('failed');
    }
  }

  function mainPage(content: ReactNode, active: MainTab) {
    return <div className="app-shell">{content}<BottomNav active={active} onNavigate={navigateTab} /></div>;
  }

  function startTransfer(start?: TransferStart) {
    setTransferStart(start);
    setTransferRun((n) => n + 1);
    open('transfer');
  }

  function enter(user: SessionUser) {
    setNotice(null);
    setStack(['home']);
    setSession(user);
  }

  if (endingSession) {
    return (
      <main className="screen welcome">
        <section className="welcome__hero" aria-busy={endingSession === 'pending'}>
          <Mascot mood={endingSession === 'pending' ? 'busy' : 'calm'} size={112} />
          {endingSession === 'pending' ? (
            <p className="muted" role="status">Encerrando sua sessão…</p>
          ) : (
            <>
              <p className="alert alert--error" role="alert">Não foi possível encerrar sua sessão no servidor. Tente de novo.</p>
              <button className="btn btn--primary" onClick={() => void endSession(notice)}>Tentar novamente</button>
            </>
          )}
        </section>
      </main>
    );
  }

  if (session === undefined) {
    return (
      <main className="screen welcome">
        <section className="welcome__hero" aria-busy={!bootError}>
          <Mascot mood={bootError ? 'calm' : 'busy'} size={112} />
          {bootError ? (
            <>
              <p className="alert alert--error" role="alert">{bootError}</p>
              <button className="btn btn--primary" onClick={() => void restore()}>Tentar de novo</button>
            </>
          ) : (
            <p className="muted" role="status">Conferindo sua sessão…</p>
          )}
        </section>
      </main>
    );
  }

  if (!session || !accountId) return <Welcome notice={notice} onSignedIn={enter} />;

  switch (view) {
    case 'statement':
      return mainPage(<StatementView statement={statement} error={error} loading={loading} onRefresh={refresh} onBack={back} />, 'statement');
    case 'pix':
      return mainPage(
        <PixHub
          accountId={accountId}
          balanceCents={statement?.balanceCents}
          onBack={back}
          onOpen={open}
          onPickContact={(contact) => startTransfer({ contact })}
          onNewTransfer={() => startTransfer()}
          onSettled={refresh}
        />, 'pix'
      );
    case 'menu':
      return mainPage(<Menu onBack={back} onOpen={open} />, 'menu');
    case 'profile':
      return (
        <Profile
          accountId={accountId}
          email={session.email}
          holderName={statement?.holderName ?? session.holderName}
          onBack={back}
          onSwitch={() => void endSession('Sessão encerrada. Entre com outra conta de teste.')}
          onLogout={() => void endSession(null)}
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
