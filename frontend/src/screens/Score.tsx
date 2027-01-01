import { getCreditProfile } from "../api";
import { formatBRL } from "../money";
import { ScoreMascot, type Mood } from "../components/Cloud";
import { Icon, type IconName } from "../components/Icon";
import { TopBar } from "../components/TopBar";
import {
  CreditLoadState,
  creditRate,
  useCreditResource,
} from "../components/CreditFlow";

export function scoreAppearance(score: number): {
  mood: Exclude<Mood, "busy">;
  tone: string;
  label: string;
  detail: string;
} {
  if (score < 550)
    return {
      mood: "sad",
      tone: "low",
      label: "Precisa de atenção",
      detail:
        "Regularize suas pendências e mantenha os pagamentos em dia para construir seu histórico.",
    };
  if (score < 750)
    return {
      mood: "calm",
      tone: "medium",
      label: "Regular",
      detail:
        "Você está construindo seu perfil de crédito. Continue com pagamentos em dia e compromissos equilibrados.",
    };
  return {
    mood: "happy",
    tone: "high",
    label: "Ótimo",
    detail:
      "Seu histórico de pagamentos e compromissos é favorável nas regras de crédito do Nimbo.",
  };
}
export function ScoreScreen({
  accountId,
  onBack,
}: {
  accountId: string;
  onBack: () => void;
}) {
  const {
    data: profile,
    loading,
    error,
    reload,
  } = useCreditResource(() => getCreditProfile(accountId));
  const appearance = profile ? scoreAppearance(profile.score) : null;
  return (
    <main className="screen credit-screen">
      <TopBar title="Nimbo Score" onBack={onBack} />
      {!profile && (
        <CreditLoadState
          loading={loading}
          error={error}
          onRetry={() => void reload()}
        />
      )}
      {profile && appearance && (
        <>
          {error && (
            <p className="alert alert--error" role="alert">
              {error}
            </p>
          )}
          <section
            className={"card credit-score-hero score-" + appearance.tone}
          >
            <span className="hint score-subtitle">Sua saúde de crédito</span>
            <ScoreMascot mood={appearance.mood} />
            <span className="score-tag">
              <Icon
                name={
                  appearance.tone === "high"
                    ? "check"
                    : appearance.tone === "low"
                      ? "closeAccount"
                      : "score"
                }
                size={17}
              />
              {appearance.label}
            </span>
            <div className="credit-score-value">
              {profile.score}
              <small> / 1000</small>
            </div>
            <div
              className="credit-score-meter"
              role="meter"
              aria-label="Nimbo Score"
              aria-valuemin={0}
              aria-valuemax={1000}
              aria-valuenow={profile.score}
            >
              <span
                className="score-progress-fill"
                style={{
                  width: Math.max(0, Math.min(100, profile.score / 10)) + "%",
                }}
              />
            </div>
            <div className="credit-score-axis score-axis-simple">
              <span>0</span>
              <span>1000</span>
            </div>
            <p className="muted">{appearance.detail}</p>
          </section>
          <section className="card stack">
            <div className="section-head">
              <h2>O que influencia seu score</h2>
              <button
                className="icon-btn"
                disabled={loading}
                aria-label="Atualizar score"
                onClick={() => void reload()}
              >
                <Icon name="refresh" size={18} />
              </button>
            </div>
            <Factor
              icon="check"
              label="Pagamentos em dia"
              detail="Faturas e parcelas pagas no prazo"
              value={String(profile.paidOnTime)}
              positive={profile.paidOnTime > 0}
            />
            <Factor
              icon="calendar"
              label="Pagamentos em atraso"
              detail="Histórico de faturas e parcelas pagas após o vencimento"
              value={String(profile.paidLate)}
              negative={profile.paidLate > 0}
            />
            <Factor
              icon="loan"
              label="Compromisso mensal"
              detail="Maior soma de parcelas em um mês"
              value={formatBRL(profile.monthlyCommitmentCents)}
              negative={
                profile.monthlyCommitmentCents > profile.monthlyCapacityCents
              }
            />
            <Factor
              icon="shield"
              label="Pendências em atraso"
              detail={
                profile.overdue
                  ? "Regularize para liberar novas operações."
                  : "Nenhuma dívida vencida atualmente."
              }
              value={profile.overdue ? "Sim" : "Não"}
              negative={profile.overdue}
            />
          </section>
          <section className="card stack">
            <h2>Seu perfil de crédito</h2>
            <dl className="details">
              <div>
                <dt>Renda simulada</dt>
                <dd>{formatBRL(profile.simulatedIncomeCents)}</dd>
              </div>
              <div>
                <dt>Saldo inicial</dt>
                <dd>{formatBRL(profile.referenceBalanceCents)}</dd>
              </div>
              <div>
                <dt>Dívidas em aberto</dt>
                <dd>{formatBRL(profile.outstandingDebtCents)}</dd>
              </div>
              <div>
                <dt>Parcela máxima</dt>
                <dd>{formatBRL(profile.installmentBudgetCents)}</dd>
              </div>
              <div>
                <dt>Juros do empréstimo</dt>
                <dd>{creditRate(profile.loanRateBps)}</dd>
              </div>
            </dl>
            <p className="hint">
              A renda é calculada pelo saldo inicial. A parcela máxima já
              considera seus compromissos, e novas movimentações não aumentam a
              renda.
            </p>
          </section>
          <section className="card stack">
            <h2>Como melhorar</h2>
            <ul className="credit-tips">
              <li>
                <Icon name="check" size={18} />
                Pague suas faturas e parcelas em dia.
              </li>
              <li>
                <Icon name="calendar" size={18} />
                Evite comprometer todo o orçamento mensal.
              </li>
              <li>
                <Icon name="shield" size={18} />
                Regularize pendências antes de contratar novo crédito.
              </li>
            </ul>
          </section>
          <p className="hint center">
            Pontuação educativa exclusiva do Nimbo. Não é score do Serasa, do
            Banco Central ou de uma instituição financeira real.
          </p>
        </>
      )}
    </main>
  );
}
function Factor({
  icon,
  label,
  detail,
  value,
  positive,
  negative,
}: {
  icon: IconName;
  label: string;
  detail: string;
  value: string;
  positive?: boolean;
  negative?: boolean;
}) {
  return (
    <div className="credit-factor">
      <span className="upcoming__icon">
        <Icon name={icon} size={21} />
      </span>
      <span>
        <strong>{label}</strong>
        <small>{detail}</small>
      </span>
      <strong
        className={
          negative ? "factor-negative" : positive ? "factor-positive" : ""
        }
      >
        {value}
      </strong>
    </div>
  );
}
