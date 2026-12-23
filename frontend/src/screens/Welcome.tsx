import { useState, type FormEvent } from 'react';
import { ApiError, createAccount, getStatement, isUuid } from '../api';
import { Logo, Mascot } from '../components/Cloud';
import { savedAccount } from '../storage';
import { asApiError } from '../useStatement';
import { shortId } from '../format';

interface Props {
  notice: string | null;
  onEnter: (accountId: string, notice?: string) => void;
}

const GONE =
  'A conta salva neste navegador não existe mais no servidor. A API guarda os dados em memória ' +
  'e os perde ao reiniciar, então abrimos uma nova conta de teste.';

export function Welcome({ notice, onEnter }: Props) {
  const saved = savedAccount();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [restoring, setRestoring] = useState(false);
  const [restoreId, setRestoreId] = useState('');

  // Envolve cada ação para bloquear cliques repetidos e mostrar o erro.
  async function run(action: () => Promise<void>) {
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(asApiError(e).message);
      setBusy(false);
    }
  }

  const openNew = (message?: string) => run(async () => onEnter(await createAccount(), message));

  // Reaproveita a conta salva; se o servidor não a conhece mais, abre outra.
  const useTestAccount = () =>
    run(async () => {
      if (!saved) return onEnter(await createAccount());
      try {
        await getStatement(saved);
        onEnter(saved);
      } catch (e) {
        if (asApiError(e).kind !== 'not_found') throw e;
        onEnter(await createAccount(), GONE);
      }
    });

  const restore = (event: FormEvent) => {
    event.preventDefault();
    const id = restoreId.trim().toLowerCase();
    if (!isUuid(id)) {
      setError('O ID precisa estar no formato UUID, como 3f2a9c1d-0b6e-4c2f-9a51-8d7e6f5a4b3c.');
      return;
    }
    void run(async () => {
      try {
        await getStatement(id);
      } catch (e) {
        const err = asApiError(e);
        throw err.kind === 'not_found'
          ? new ApiError('not_found', 'Nenhuma conta com esse ID foi encontrada no servidor.')
          : err;
      }
      onEnter(id);
    });
  };

  return (
    <main className="screen welcome">
      <header className="welcome__brand">
        <Logo size={44} />
        <span className="brand-name">Nimbo</span>
      </header>

      <section className="welcome__hero">
        <Mascot mood={busy ? 'busy' : 'calm'} size={112} />
        <h1>Seu banco leve, para testar sem medo.</h1>
        <p className="muted">
          Um simulador de conta digital. Experimente créditos de teste, Pix simulado e extrato com valores e dados fictícios.
        </p>
      </section>

      {notice && (
        <p className="alert alert--info" role="status">
          {notice}
        </p>
      )}
      {error && (
        <p className="alert alert--error" role="alert">
          {error}
        </p>
      )}

      <div className="stack">
        <button className="btn btn--primary" onClick={useTestAccount} disabled={busy}>
          {busy ? 'Conectando…' : 'Usar conta de teste'}
        </button>
        {saved && (
          <p className="hint center">
            Continuará a conta {shortId(saved)}, salva neste navegador.
          </p>
        )}
        {saved && (
          <button className="btn btn--secondary" onClick={() => openNew()} disabled={busy}>
            Abrir uma nova conta de teste
          </button>
        )}

        {restoring ? (
          <form className="card stack" onSubmit={restore}>
            <label className="field">
              <span className="field__label">ID da conta</span>
              <input
                className="input input--mono"
                value={restoreId}
                onChange={(e) => setRestoreId(e.target.value)}
                placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
                autoComplete="off"
                spellCheck={false}
                autoFocus
              />
            </label>
            <button className="btn btn--secondary" type="submit" disabled={busy}>
              Restaurar conta
            </button>
          </form>
        ) : (
          <button className="btn btn--ghost" onClick={() => setRestoring(true)} disabled={busy}>
            Restaurar pelo ID
          </button>
        )}
      </div>

      <footer className="disclaimer">
        Ambiente de demonstração: sem dinheiro real, sem senha e sem dados pessoais. A conta de teste é identificada
        apenas por um ID guardado neste navegador; não existe login.
      </footer>
    </main>
  );
}
