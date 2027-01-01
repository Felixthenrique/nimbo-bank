import { MoneyInput } from "../components/MoneyInput";
import { useState, type FormEvent } from "react";
import {
  getCreditProfile,
  listCreditLoans,
  quoteLoan,
  contractLoan,
  payLoanInstallment,
  type CreditLoan,
  type LoanQuote,
  type LoanInstallment,
} from "../api";
import { asApiError } from "../useStatement";
import { formatBRL, parseBRL } from "../money";
import { Mascot } from "../components/Cloud";
import { Icon } from "../components/Icon";
import { TopBar } from "../components/TopBar";
import { Dropdown } from "../components/Dropdown";
import {
  CreditConfirmation,
  CreditLoadState,
  PendingCreditNotice,
  CreditSummary,
  creditDate,
  creditRate,
  useCreditResource,
  type CreditAction,
} from "../components/CreditFlow";

export function LoanScreen({
  accountId,
  onBack,
  onSettled,
  onScore,
}: {
  accountId: string;
  onBack: () => void;
  onSettled: () => void;
  onScore: () => void;
}) {
  const { data, error, loading, reload } = useCreditResource(async () => {
    const [profile, loans] = await Promise.all([
      getCreditProfile(accountId),
      listCreditLoans(accountId),
    ]);
    return { profile, loans };
  });
  const [amountText, setAmountText] = useState("");
  const [months, setMonths] = useState(12);
  const [quote, setQuote] = useState<LoanQuote | null>(null);
  const [quoting, setQuoting] = useState(false);
  const [formError, setFormError] = useState("");
  const [action, setAction] = useState<CreditAction | null>(null);
  const [success, setSuccess] = useState<CreditLoan | null>(null);
  const [feedback, setFeedback] = useState("");
  const profile = data?.profile;

  function done() {
    setAction(null);
  }
  function settled(message: string) {
    setFeedback(message);
    onSettled();
    void reload();
  }
  async function simulate(event: FormEvent) {
    event.preventDefault();
    if (quoting) return;
    const amount = parseBRL(amountText);
    if (amount === null || amount < 10_000 || amount > 4_500_000) {
      setFormError("Digite um valor entre R$ 100,00 e R$ 45.000,00.");
      return;
    }
    setFormError("");
    setQuote(null);
    setQuoting(true);
    try {
      setQuote(await quoteLoan(accountId, amount, months));
    } catch (e) {
      setFormError(asApiError(e).message);
    } finally {
      setQuoting(false);
    }
  }
  function contract() {
    if (!quote) return;
    const selected = quote;
    if (Date.parse(selected.expiresAt) <= Date.now()) {
      setQuote(null);
      setFormError("Esta simulação expirou. Faça uma nova simulação.");
      return;
    }
    setAction({
      title: "Contratar empréstimo",
      label: "Confirmar contratação",
      operation: {
        type: "LOAN_CONTRACT",
        amountCents: selected.principalCents,
        toAccountId: selected.quoteId,
      },
      summary: (
        <section className="card stack">
          <h2>Você receberá</h2>
          <strong className="credit-value">
            {formatBRL(selected.principalCents)}
          </strong>
          <dl className="details">
            <div>
              <dt>Parcelas</dt>
              <dd>
                {selected.months}x de {formatBRL(selected.installmentCents)}
              </dd>
            </div>
            <div>
              <dt>Juros</dt>
              <dd>{creditRate(selected.rateBps)}</dd>
            </div>
            <div>
              <dt>Total a pagar</dt>
              <dd>{formatBRL(selected.totalCents)}</dd>
            </div>
          </dl>
          <p className="hint">Sem IOF ou tarifas adicionais.</p>
        </section>
      ),
      run: async (token) => {
        const result = await contractLoan(
          accountId,
          selected.quoteId,
          selected.principalCents,
          token,
        );
        setSuccess(result);
        setQuote(null);
        settled("Empréstimo contratado.");
      },
    });
  }
  function pay(loan: CreditLoan, installment: LoanInstallment) {
    setFeedback("");
    setAction({
      title: "Pagar parcela",
      label: "Confirmar pagamento",
      operation: {
        type: "LOAN_REPAYMENT",
        amountCents: installment.amountCents,
        toAccountId: loan.loanId,
        installments: installment.number,
      },
      summary: (
        <CreditSummary
          title={"Parcela " + installment.number + " de " + loan.months}
          value={formatBRL(installment.amountCents)}
          detail={
            "Vencimento: " +
            creditDate(installment.dueDate) +
            ". O valor será debitado da sua conta."
          }
        />
      ),
      run: async (token) => {
        await payLoanInstallment(
          accountId,
          loan.loanId,
          installment.number,
          installment.amountCents,
          token,
        );
        settled("Parcela paga com sucesso!");
      },
    });
  }
  if (action)
    return (
      <CreditConfirmation
        accountId={accountId}
        action={action}
        onDone={done}
        onCancel={() => {
          setAction(null);
          void reload();
        }}
      />
    );
  if (success)
    return (
      <main className="screen credit-screen">
        <TopBar title="Empréstimo concluído" onBack={() => setSuccess(null)} />
        <div className="card stack credit-success">
          <Mascot mood="happy" size={130} />
          <span className="success-pill">
            <Icon name="check" size={18} /> Contratado
          </span>
          <h2>Dinheiro na conta!</h2>
          <strong className="credit-value">
            {formatBRL(success.principalCents)}
          </strong>
          <p className="muted">
            Seu empréstimo foi contratado. O valor já está no saldo.
          </p>
          <dl className="details">
            <div>
              <dt>Parcelas</dt>
              <dd>
                {success.months}x de {formatBRL(success.installmentCents)}
              </dd>
            </div>
            <div>
              <dt>Primeiro vencimento</dt>
              <dd>{creditDate(success.installments[0].dueDate)}</dd>
            </div>
            <div>
              <dt>Total a pagar</dt>
              <dd>{formatBRL(success.totalCents)}</dd>
            </div>
          </dl>
          <button
            className="btn btn--primary"
            onClick={() => {
              setSuccess(null);
              setFeedback("");
            }}
          >
            Ver meus empréstimos
          </button>
        </div>
      </main>
    );
  return (
    <main className="screen credit-screen">
      <TopBar title="Empréstimo" onBack={onBack} />
      <PendingCreditNotice accountId={accountId} onRefresh={reload} />
      {!profile && (
        <CreditLoadState
          loading={loading}
          error={error}
          onRetry={() => void reload()}
        />
      )}
      {profile && (
        <>
          {error && (
            <p role="alert" className="alert alert--error">
              {error}
            </p>
          )}
          {feedback && (
            <div className="credit-feedback" role="status">
              <Mascot mood="happy" size={45} />
              <span>{feedback}</span>
            </div>
          )}
          <section className="credit-loan-hero">
            <div>
              <small>Disponível para simular em 12 meses</small>
              <strong>{formatBRL(profile.maximumLoan12MonthsCents)}</strong>
              <small>
                Capacidade de parcela:{" "}
                {formatBRL(profile.installmentBudgetCents)}/mês
              </small>
            </div>
            <Mascot mood={profile.overdue ? "sad" : "calm"} size={84} />
          </section>
          <p className="hint">
            O valor depende do prazo, do score e dos compromissos do seu perfil.
            A simulação confirma as condições.
          </p>
          <button className="btn btn--secondary" onClick={onScore}>
            <Icon name="score" size={18} />
            Ver Nimbo Score
          </button>
          <section className="card stack">
            <h2>Simular empréstimo</h2>
            {profile.overdue && (
              <p className="alert alert--error">
                Regularize os pagamentos em atraso para liberar novas
                simulações.
              </p>
            )}
            <form className="stack" onSubmit={(e) => void simulate(e)}>
              <label className="field">
                <span className="field__label">Quanto você precisa?</span>
                <span className="money-input">
                  <span className="money-input__prefix" aria-hidden="true">
                    R$
                  </span>
                  <MoneyInput
                    aria-label="Quanto você precisa?"
                    placeholder="0,00"
                    value={amountText}
                    onValueChange={(value) => {
                      setAmountText(value);
                      setQuote(null);
                      setFormError("");
                    }}
                    disabled={quoting}
                  />
                </span>
              </label>
              <Dropdown
                label="Em quantas parcelas?"
                disabled={quoting}
                value={String(months)}
                onChange={(value) => {
                  setMonths(Number(value));
                  setQuote(null);
                  setFormError("");
                }}
                options={Array.from({ length: 22 }, (_, i) => ({
                  value: String(i + 3),
                  label: i + 3 + " parcelas",
                }))}
              />
              {formError && (
                <p className="alert alert--error" role="alert">
                  {formError}
                </p>
              )}
              <button
                className="btn btn--primary"
                type="submit"
                disabled={
                  quoting ||
                  profile.overdue ||
                  profile.installmentBudgetCents === 0
                }
              >
                {quoting ? "Simulando…" : "Simular empréstimo"}
              </button>
            </form>
            {quote && (
              <div
                className="credit-quote stack"
                aria-label="Resultado da simulação"
              >
                <span className="hint">Sua parcela mensal</span>
                <strong className="credit-value">
                  {formatBRL(quote.installmentCents)}
                </strong>
                <dl className="details">
                  <div>
                    <dt>Valor solicitado</dt>
                    <dd>{formatBRL(quote.principalCents)}</dd>
                  </div>
                  <div>
                    <dt>Prazo</dt>
                    <dd>{quote.months} meses</dd>
                  </div>
                  <div>
                    <dt>Taxa mensal</dt>
                    <dd>{creditRate(quote.rateBps)}</dd>
                  </div>
                  <div>
                    <dt>Juros totais</dt>
                    <dd>{formatBRL(quote.totalInterestCents)}</dd>
                  </div>
                  <div>
                    <dt>Total a pagar</dt>
                    <dd>{formatBRL(quote.totalCents)}</dd>
                  </div>
                </dl>
                <p className="hint">
                  Condições válidas por 10 minutos, sujeitas à confirmação.
                </p>
                <button className="btn btn--primary" onClick={contract}>
                  Contratar empréstimo
                </button>
              </div>
            )}
          </section>
          <section className="card stack">
            <div className="section-head">
              <h2>Meus empréstimos</h2>
              <button
                className="icon-btn"
                aria-label="Atualizar empréstimos"
                disabled={loading}
                onClick={() => void reload()}
              >
                <Icon name="refresh" size={18} />
              </button>
            </div>
            {!data?.loans.length && (
              <p className="muted">
                Você ainda não tem empréstimos contratados.
              </p>
            )}
            {data?.loans.map((loan) => {
              const next = loan.installments.find((i) => i.status !== "PAID");
              return (
                <article className="credit-loan-item" key={loan.loanId}>
                  <div className="section-head">
                    <strong>{formatBRL(loan.principalCents)}</strong>
                    <span
                      className={
                        "credit-invoice-status status-" +
                        loan.status.toLowerCase()
                      }
                    >
                      {loan.status === "PAID"
                        ? "Quitado"
                        : loan.status === "OVERDUE"
                          ? "Em atraso"
                          : "Ativo"}
                    </span>
                  </div>
                  <p className="hint">
                    Saldo a pagar: {formatBRL(loan.remainingCents)}
                  </p>
                  <div className="credit-two-col">
                    <div>
                      <small>Parcela</small>
                      <strong>{formatBRL(loan.installmentCents)}</strong>
                    </div>
                    <div>
                      <small>Prazo</small>
                      <strong>{loan.months} meses</strong>
                    </div>
                  </div>
                  {next && (
                    <button
                      className="btn btn--primary"
                      onClick={() => pay(loan, next)}
                      disabled={loading}
                    >
                      Pagar parcela {next.number}
                    </button>
                  )}
                  <details className="credit-installments">
                    <summary>Ver todas as parcelas</summary>
                    <ul>
                      {loan.installments.map((i) => (
                        <li key={i.number}>
                          <span>
                            <strong>Parcela {i.number}</strong>
                            <small>{creditDate(i.dueDate)}</small>
                          </span>
                          <span>
                            <strong>{formatBRL(i.amountCents)}</strong>
                            <small
                              className={
                                "installment-" + i.status.toLowerCase()
                              }
                            >
                              {i.status === "PAID"
                                ? "Paga"
                                : i.status === "OVERDUE"
                                  ? "Em atraso"
                                  : "Pendente"}
                            </small>
                          </span>
                        </li>
                      ))}
                    </ul>
                  </details>
                </article>
              );
            })}
          </section>
        </>
      )}
    </main>
  );
}
