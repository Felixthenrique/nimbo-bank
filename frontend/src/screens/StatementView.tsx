import { useState } from "react";
import type { ApiError, Statement } from "../api";
import { Mascot } from "../components/Cloud";
import { BalanceCard } from "../components/BalanceCard";
import { TabHeading } from "../components/TabHeading";
import { BrandBar } from "../components/BrandBar";
import { balanceHidden, saveBalanceHidden } from "../storage";
import { Icon } from "../components/Icon";
import { TransactionList } from "../components/TransactionList";
import { TransactionReceipt } from "../components/TransactionReceipt";
import { periodError, presetLabel, presetRange, type Preset } from "../history";
import { useStatementHistory } from "../useStatementHistory";

interface Props {
  statement: Statement | null;
  error: ApiError | null;
  loading: boolean;
  onRefresh: () => void;
  onBack: () => void;
  accountId: string;
  onProfile?: () => void;
}

const PRESETS: Preset[] = ["all", "today", "7d", "30d", "month", "custom"];

export function StatementView({
  statement,
  error,
  loading,
  onRefresh,
  onBack,
  accountId,
  onProfile,
}: Props) {
  const [hidden, setHidden] = useState(balanceHidden);
  const [preset, setPreset] = useState<Preset>("all");
  const [start, setStart] = useState("");
  const [end, setEnd] = useState("");
  const [query, setQuery] = useState("");
  const [selectedId, setSelectedId] = useState<string | null>(null);

  const [refreshVersion, setRefreshVersion] = useState(0);
  const rangeError = periodError({ start, end });
  const filtering = preset !== "all" || query.trim() !== "";
  const history = useStatementHistory(
    accountId,
    { start, end, query },
    refreshVersion,
  );
  const page = history.page;
  const filtered = page?.transactions ?? [];
  const hasHistory =
    filtering ||
    (statement?.transactions.length ?? 0) > 0 ||
    filtered.length > 0;
  const balance = page?.balanceCents ?? statement?.balanceCents;

  function refreshHistory() {
    onRefresh();
    setRefreshVersion((v) => v + 1);
  }

  function choosePreset(next: Preset) {
    setPreset(next);
    // "Período" mantém as datas atuais para o usuário ajustar; os demais atalhos as recalculam.
    if (next !== "custom") {
      const range = presetRange(next);
      setStart(range.start);
      setEnd(range.end);
    }
  }

  function clear() {
    choosePreset("all");
    setQuery("");
  }

  const selected = selectedId
    ? filtered.find((t) => t.transactionId === selectedId)
    : undefined;
  if (selected)
    return (
      <TransactionReceipt
        transaction={selected}
        onBack={() => setSelectedId(null)}
      />
    );

  return (
    <main className="screen statement-screen">
      {accountId && onProfile && (
        <BrandBar accountId={accountId} onProfile={onProfile} />
      )}
      {onProfile ? (
        <TabHeading
          title="Extrato"
          action={
            <button
              className="icon-btn"
              onClick={refreshHistory}
              disabled={loading || history.busy}
              aria-label="Atualizar extrato"
            >
              <Icon name="refresh" size={20} />
            </button>
          }
        />
      ) : (
        <header className="topbar">
          <button className="icon-btn" onClick={onBack} aria-label="Voltar">
            <Icon name="back" />
          </button>
          <h1 className="topbar__title">Extrato</h1>
          <button
            className="icon-btn"
            onClick={refreshHistory}
            disabled={loading || history.busy}
            aria-label="Atualizar extrato"
          >
            <Icon name="refresh" size={20} />
          </button>
        </header>
      )}

      {balance !== undefined && (
        <BalanceCard
          label="Saldo atual"
          cents={balance}
          hidden={hidden}
          onToggle={() => {
            saveBalanceHidden(!hidden);
            setHidden(!hidden);
          }}
        >
          <span className="hint" aria-live="polite">
            {page
              ? `${filtered.length} ${filtered.length === 1 ? "lançamento" : "lançamentos"} ${page.nextCursor ? (filtered.length === 1 ? "carregado" : "carregados") : filtering ? (filtered.length === 1 ? "encontrado" : "encontrados") : ""}`.trim()
              : rangeError
                ? "Período inválido"
                : history.error
                  ? "Consulta indisponível"
                  : "Consultando extrato…"}
          </span>
        </BalanceCard>
      )}

      {error && (
        <p className="alert alert--error" role="alert">
          Não foi possível carregar o extrato. {error.message}
        </p>
      )}

      {history.error && (
        <p className="alert alert--error" role="alert">
          Não foi possível consultar o extrato. {history.error.message}
        </p>
      )}

      {history.busy && !page && !hasHistory && (
        <div className="empty">
          <Mascot mood="busy" size={72} />
          <p>Carregando extrato…</p>
        </div>
      )}

      {page && !hasHistory && (
        <div className="empty">
          <Mascot mood="calm" size={80} />
          <p>
            Seu extrato está vazio. As operações aparecem aqui assim que forem
            concluídas.
          </p>
        </div>
      )}

      {hasHistory && (
        <>
          <section className="filters" aria-label="Filtros do extrato">
            <label className="search">
              <Icon name="search" size={18} />
              <input
                type="search"
                value={query}
                maxLength={200}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Buscar movimentação"
                aria-label="Buscar no extrato"
              />
            </label>
            <div className="quick" role="group" aria-label="Período">
              {PRESETS.map((p) => (
                <button
                  key={p}
                  type="button"
                  className={`chip chip--light ${preset === p ? "is-selected" : ""}`}
                  aria-pressed={preset === p}
                  onClick={() => choosePreset(p)}
                >
                  {presetLabel[p]}
                </button>
              ))}
            </div>
            {preset === "custom" && (
              <div className="date-range">
                <label className="field">
                  <span className="field__label">De</span>
                  <input
                    className={`input ${rangeError ? "is-invalid" : ""}`}
                    type="date"
                    value={start}
                    max={end || undefined}
                    onChange={(e) => setStart(e.target.value)}
                  />
                </label>
                <label className="field">
                  <span className="field__label">Até</span>
                  <input
                    className={`input ${rangeError ? "is-invalid" : ""}`}
                    type="date"
                    value={end}
                    min={start || undefined}
                    onChange={(e) => setEnd(e.target.value)}
                  />
                </label>
              </div>
            )}
            {rangeError && (
              <p className="field__error" role="alert">
                {rangeError}
              </p>
            )}
          </section>

          {filtered.length > 0 ? (
            <section className="card">
              <TransactionList
                items={filtered}
                onSelect={(t) => setSelectedId(t.transactionId)}
              />
              {page?.nextCursor && (
                <button
                  className="btn btn--text"
                  onClick={() => void history.loadMore()}
                  disabled={history.busy}
                >
                  {history.busy ? "Carregando…" : "Carregar mais"}
                </button>
              )}
            </section>
          ) : history.busy ? (
            <div className="empty" role="status">
              <Mascot mood="busy" size={56} />
              <p>Carregando extrato…</p>
            </div>
          ) : (
            !rangeError &&
            !history.error &&
            page && (
              <div className="empty">
                <Mascot mood="calm" size={72} />
                <p>Nenhum lançamento encontrado com esses filtros.</p>
                <button className="btn btn--text" onClick={clear}>
                  Limpar filtros
                </button>
              </div>
            )
          )}
        </>
      )}
    </main>
  );
}
