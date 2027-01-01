import {
  Component,
  Suspense,
  lazy,
  type ComponentType,
  type ReactNode,
} from "react";
import { Mascot } from "./Cloud";
import { TopBar } from "./TopBar";

/** Load each route once, and render it synchronously after a successful prefetch. */
export function prefetchableScreen<P extends object>(
  load: () => Promise<{ default: ComponentType<P> }>,
) {
  let resolved: ComponentType<P> | undefined;
  let pending: Promise<{ default: ComponentType<P> }> | undefined;
  function preload() {
    pending ??= load()
      .then((module) => {
        resolved = module.default;
        return module;
      })
      .catch((error) => {
        pending = undefined;
        throw error;
      });
    return pending;
  }
  const Deferred = lazy(preload);
  function Screen(props: P) {
    const Ready = resolved ?? Deferred;
    return <Ready {...props} />;
  }
  return { Screen, preload };
}

type Props = { title: string; onBack: () => void; children: ReactNode };

/** Keep the current screen navigable while a route downloads, including after a stale deployment. */
export function LazyScreen({ title, onBack, children }: Props) {
  return (
    <ScreenErrorBoundary title={title} onBack={onBack}>
      <Suspense fallback={<ScreenState title={title} onBack={onBack} />}>
        {children}
      </Suspense>
    </ScreenErrorBoundary>
  );
}

class ScreenErrorBoundary extends Component<Props, { failed: boolean }> {
  state = { failed: false };

  static getDerivedStateFromError() {
    return { failed: true };
  }

  render() {
    return this.state.failed ? (
      <ScreenState title={this.props.title} onBack={this.props.onBack} failed />
    ) : (
      this.props.children
    );
  }
}

function ScreenState({
  title,
  onBack,
  failed = false,
}: Omit<Props, "children"> & { failed?: boolean }) {
  return (
    <main className="screen route-state">
      <TopBar title={title} onBack={onBack} />
      <section className="route-state__content empty" aria-busy={!failed}>
        <Mascot mood={failed ? "sad" : "busy"} size={90} />
        {failed ? (
          <>
            <p role="alert">
              Não foi possível abrir esta tela. Verifique sua conexão e
              recarregue a página.
            </p>
            <button
              className="btn btn--primary"
              onClick={() => window.location.reload()}
            >
              Recarregar página
            </button>
          </>
        ) : (
          <p role="status">Carregando…</p>
        )}
      </section>
    </main>
  );
}
