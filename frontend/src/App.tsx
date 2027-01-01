import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from "react";
import {
  currentUser,
  logout,
  onSessionEnd,
  forgetCsrf,
  type SessionUser,
} from "./api";
import { Mascot } from "./components/Cloud";
import { LazyScreen, prefetchableScreen } from "./components/LazyScreen";
import type { ExitTo } from "./components/Result";
import { Home } from "./screens/Home";
import { BottomNav, type MainTab } from "./components/BottomNav";
import { Menu } from "./screens/Menu";
import { Profile } from "./screens/Profile";
import { PixHub } from "./screens/PixHub";
import { PixKeys } from "./screens/PixKeys";
import { PixPaste } from "./screens/PixPaste";
import { PixTransfer } from "./screens/PixTransfer";
import { Security } from "./screens/Security";
import { StatementView } from "./screens/StatementView";
import { Welcome } from "./screens/Welcome";
import type { PixCode } from "./pixCode";
import { clearLegacyAccess, type PixContact } from "./storage";
import { asApiError, useStatement } from "./useStatement";

export type View =
  | "home"
  | "statement"
  | "pix"
  | "transfer"
  | "keys"
  | "scan"
  | "paste"
  | "receive"
  | "menu"
  | "profile"
  | "security"
  | "credit"
  | "credit-card"
  | "loan"
  | "score"
  | "reserve";

const { Screen: CreditHub, preload: preloadCreditHub } = prefetchableScreen<
  Parameters<typeof import("./screens/CreditHub").CreditHub>[0]
>(() => import("./screens/CreditHub").then((m) => ({ default: m.CreditHub })));
const { Screen: CreditCardScreen, preload: preloadCreditCardScreen } =
  prefetchableScreen<
    Parameters<typeof import("./screens/CreditCard").CreditCardScreen>[0]
  >(() =>
    import("./screens/CreditCard").then((m) => ({
      default: m.CreditCardScreen,
    })),
  );
const { Screen: LoanScreen, preload: preloadLoanScreen } = prefetchableScreen<
  Parameters<typeof import("./screens/Loan").LoanScreen>[0]
>(() => import("./screens/Loan").then((m) => ({ default: m.LoanScreen })));
const { Screen: ReserveScreen, preload: preloadReserveScreen } =
  prefetchableScreen<
    Parameters<typeof import("./screens/Reserve").ReserveScreen>[0]
  >(() =>
    import("./screens/Reserve").then((m) => ({ default: m.ReserveScreen })),
  );
const { Screen: ScoreScreen, preload: preloadScoreScreen } = prefetchableScreen<
  Parameters<typeof import("./screens/Score").ScoreScreen>[0]
>(() => import("./screens/Score").then((m) => ({ default: m.ScoreScreen })));
const { Screen: PixScan, preload: preloadPixScan } = prefetchableScreen<
  Parameters<typeof import("./screens/PixScan").PixScan>[0]
>(() => import("./screens/PixScan").then((m) => ({ default: m.PixScan })));
const { Screen: PixReceive, preload: preloadPixReceive } = prefetchableScreen<
  Parameters<typeof import("./screens/PixReceive").PixReceive>[0]
>(() =>
  import("./screens/PixReceive").then((m) => ({ default: m.PixReceive })),
);

type TransferStart = { contact: PixContact } | { code: PixCode } | undefined;

const LEGACY_NOTICE =
  "Contas de teste abertas antes do login continuam guardadas no servidor, mas não dá para entrar nelas " +
  "nem recuperá-las pelo ID. Crie uma conta de teste nova.";
const GUEST_EXPIRED_NOTICE =
  "Seu acesso temporário terminou. Experimente novamente ou crie uma conta de teste.";
const EXPIRED_NOTICE =
  "Sua sessão terminou (saída, inatividade ou reinício do servidor). Entre de novo para continuar.";

export function App() {
  // undefined: ainda conferindo a sessão no servidor; null: ninguém logado.
  const [session, setSession] = useState<SessionUser | null | undefined>(
    undefined,
  );
  // Pilha de telas: o voltar sempre leva à tela de onde o usuário veio.
  const [stack, setStack] = useState<View[]>(["home"]);
  const [transferStart, setTransferStart] = useState<TransferStart>(undefined);
  // Muda a cada nova transferência para montar o fluxo do zero.
  const [transferRun, setTransferRun] = useState(0);
  const [notice, setNotice] = useState<string | null>(null);
  const [bootError, setBootError] = useState<string | null>(null);
  const [endingSession, setEndingSession] = useState<
    "pending" | "failed" | null
  >(null);
  const accountId = session?.accountId ?? null;
  const { statement, error, loading, updatedAt, refresh } =
    useStatement(accountId);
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
      if (err.kind === "unauthenticated") {
        setSession(null);
        if (err.code === "GUEST_SESSION_EXPIRED")
          setNotice(GUEST_EXPIRED_NOTICE);
        else if (hadLegacyAccount) setNotice(LEGACY_NOTICE);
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
  const guestActive = useRef(false);
  guestActive.current = Boolean(session?.guestExpiresAt);
  useEffect(
    () =>
      onSessionEnd(() => {
        // Na abertura (session ainda undefined) o 401 só significa "ninguém logado".
        if (!signedIn.current) return;
        signedIn.current = false;
        setSession(null);
        setStack(["home"]);
        setNotice(guestActive.current ? GUEST_EXPIRED_NOTICE : EXPIRED_NOTICE);
      }),
    [],
  );

  // The server enforces absolute expiry; also remove the old screen while idle.
  useEffect(() => {
    if (!session?.guestExpiresAt) return;
    const expires = Date.parse(session.guestExpiresAt);
    if (!Number.isFinite(expires)) return;
    let timer: number | undefined;
    const expire = () => {
      window.clearTimeout(timer);
      const remaining = expires - Date.now();
      if (remaining > 0) {
        timer = window.setTimeout(expire, Math.max(1, remaining));
        return;
      }
      signedIn.current = false;
      forgetCsrf();
      setSession(null);
      setStack(["home"]);
      setNotice(GUEST_EXPIRED_NOTICE);
    };
    expire();
    document.addEventListener("visibilitychange", expire);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", expire);
    };
  }, [session?.accountId, session?.guestExpiresAt]);

  // Preserve the lean sign-in bundle; warm all frequently used routes only
  // after the authenticated statement arrives, during browser idle time.
  useEffect(() => {
    if (!accountId || !statement) return;
    let stopped = false;
    const warm = () => {
      void Promise.allSettled([
        preloadCreditHub(),
        preloadCreditCardScreen(),
        preloadLoanScreen(),
        preloadReserveScreen(),
        preloadScoreScreen(),
      ]).then(() => {
        if (!stopped)
          void Promise.allSettled([preloadPixScan(), preloadPixReceive()]);
      });
    };
    const id = window.requestIdleCallback
      ? window.requestIdleCallback(warm, { timeout: 1200 })
      : window.setTimeout(warm, 150);
    return () => {
      stopped = true;
      if (window.cancelIdleCallback) window.cancelIdleCallback(id);
      else window.clearTimeout(id);
    };
  }, [accountId, Boolean(statement)]);

  useEffect(() => {
    window.scrollTo(0, 0);
  }, [view, accountId]);

  const open = (next: View) => setStack((s) => [...s, next]);
  const back = () => setStack((s) => (s.length > 1 ? s.slice(0, -1) : s));
  const exit = (to: ExitTo) =>
    setStack(to === "home" ? ["home"] : ["home", "statement"]);

  // Os atalhos principais não acumulam telas na pilha.
  function navigateTab(tab: MainTab) {
    setStack(tab === "home" ? ["home"] : ["home", tab]);
  }

  // Esconde os dados imediatamente, mas libera um novo login só após o servidor encerrar a sessão.
  // Assim um logout lento não pode invalidar a sessão recém-aberta de outra conta.
  async function endSession(message: string | null) {
    signedIn.current = false;
    setEndingSession("pending");
    setSession(null);
    setStack(["home"]);
    setNotice(message);
    try {
      await logout();
      setEndingSession(null);
    } catch (e) {
      setEndingSession(
        asApiError(e).kind === "unauthenticated" ? null : "failed",
      );
    }
  }

  function mainPage(content: ReactNode, active: MainTab) {
    return (
      <div className="app-shell">
        <BottomNav
          active={active}
          onNavigate={navigateTab}
          accountId={accountId ?? undefined}
          onProfile={() => open("profile")}
        />
        {content}
      </div>
    );
  }

  function startTransfer(start?: TransferStart) {
    setTransferStart(start);
    setTransferRun((n) => n + 1);
    open("transfer");
  }

  function enter(user: SessionUser) {
    setNotice(null);
    setStack(["home"]);
    setSession(user);
  }

  if (endingSession) {
    return (
      <main className="screen welcome session-state">
        <section
          className="welcome__hero"
          aria-busy={endingSession === "pending"}
        >
          <Mascot
            mood={endingSession === "pending" ? "busy" : "calm"}
            size={112}
          />
          {endingSession === "pending" ? (
            <p className="muted" role="status">
              Encerrando sua sessão…
            </p>
          ) : (
            <>
              <p className="alert alert--error" role="alert">
                Não foi possível encerrar sua sessão no servidor. Tente de novo.
              </p>
              <button
                className="btn btn--primary"
                onClick={() => void endSession(notice)}
              >
                Tentar novamente
              </button>
            </>
          )}
        </section>
      </main>
    );
  }

  if (session === undefined) {
    return (
      <main className="screen welcome session-state">
        <section className="welcome__hero" aria-busy={!bootError}>
          <Mascot mood={bootError ? "calm" : "busy"} size={112} />
          {bootError ? (
            <>
              <p className="alert alert--error" role="alert">
                {bootError}
              </p>
              <button
                className="btn btn--primary"
                onClick={() => void restore()}
              >
                Tentar de novo
              </button>
            </>
          ) : (
            <p className="muted" role="status">
              Conferindo sua sessão…
            </p>
          )}
        </section>
      </main>
    );
  }

  if (!session || !accountId)
    return <Welcome notice={notice} onSignedIn={enter} />;

  switch (view) {
    case "credit":
      return mainPage(
        <LazyScreen key="CreditHub" title="Crédito" onBack={back}>
          <CreditHub
            key={accountId}
            accountId={accountId}
            onBack={back}
            onOpen={open}
            onProfile={() => open("profile")}
          />
        </LazyScreen>,
        "credit",
      );
    case "credit-card":
      return (
        <LazyScreen
          key="CreditCardScreen"
          title="Cartão de crédito"
          onBack={back}
        >
          <CreditCardScreen
            key={accountId}
            accountId={accountId}
            onBack={back}
            onSettled={refresh}
          />
        </LazyScreen>
      );
    case "loan":
      return (
        <LazyScreen key="LoanScreen" title="Empréstimo" onBack={back}>
          <LoanScreen
            key={accountId}
            accountId={accountId}
            onBack={back}
            onSettled={refresh}
            onScore={() => open("score")}
          />
        </LazyScreen>
      );
    case "reserve":
      return (
        <LazyScreen key="ReserveScreen" title="Nimbo Reserva" onBack={back}>
          <ReserveScreen
            key={accountId}
            accountId={accountId}
            onBack={back}
            onSettled={refresh}
          />
        </LazyScreen>
      );
    case "score":
      return (
        <LazyScreen key="ScoreScreen" title="Nimbo Score" onBack={back}>
          <ScoreScreen key={accountId} accountId={accountId} onBack={back} />
        </LazyScreen>
      );
    case "statement":
      return mainPage(
        <StatementView
          key={accountId}
          accountId={accountId}
          onProfile={() => open("profile")}
          statement={statement}
          error={error}
          loading={loading}
          onRefresh={refresh}
          onBack={back}
        />,
        "statement",
      );
    case "pix":
      return mainPage(
        <PixHub
          accountId={accountId}
          onBack={back}
          onOpen={open}
          onPickContact={(contact) => startTransfer({ contact })}
          onNewTransfer={() => startTransfer()}
          onSettled={refresh}
          onProfile={() => open("profile")}
        />,
        "pix",
      );
    case "menu":
      return mainPage(
        <Menu
          onBack={back}
          onOpen={open}
          accountId={accountId}
          holderName={statement?.holderName ?? session.holderName}
          onProfile={() => open("profile")}
        />,
        "menu",
      );
    case "profile":
      return (
        <Profile
          accountId={accountId}
          email={session.guestExpiresAt ? undefined : session.email}
          temporaryAccess={Boolean(session.guestExpiresAt)}
          holderName={statement?.holderName ?? session.holderName}
          onBack={back}
          onSwitch={() =>
            void endSession("Sessão encerrada. Entre com outra conta de teste.")
          }
          onLogout={() =>
            void endSession(
              session.guestExpiresAt
                ? "Demonstração encerrada. Experimente novamente quando quiser."
                : null,
            )
          }
          onSecurity={() => open("security")}
        />
      );
    case "security":
      return <Security accountId={accountId} onBack={back} />;
    case "keys":
      return (
        <PixKeys
          accountId={accountId}
          temporaryAccess={Boolean(session.guestExpiresAt)}
          onBack={back}
        />
      );
    case "scan":
      return (
        <LazyScreen key="scan" title="Ler QR Code" onBack={back}>
          <PixScan
            onBack={back}
            onCode={(code) => startTransfer({ code })}
            onPaste={() => open("paste")}
          />
        </LazyScreen>
      );
    case "paste":
      return (
        <PixPaste onBack={back} onCode={(code) => startTransfer({ code })} />
      );
    case "receive":
      return (
        <LazyScreen key="receive" title="Gerar QR Code" onBack={back}>
          <PixReceive accountId={accountId} onBack={back} />
        </LazyScreen>
      );
  }

  if (view === "transfer" && statement) {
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
        guestExpiresAt={session.guestExpiresAt}
        statement={statement}
        error={error}
        loading={loading}
        updatedAt={updatedAt}
        onRefresh={refresh}
        onNavigate={(target) =>
          target === "transfer" ? startTransfer() : open(target)
        }
        onProfile={() => open("profile")}
      />
    </>,
    "home",
  );
}
