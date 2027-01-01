import { useState } from "react";
import {
  checkPendingReserve,
  getReserve,
  hasPendingReserve,
  redeemReserve,
  saveReserve,
  type Transaction,
} from "../api";
import { AmountField } from "../components/AmountField";
import { Mascot } from "../components/Cloud";
import {
  CreditConfirmation,
  CreditLoadState,
  useCreditResource,
  type CreditAction,
} from "../components/CreditFlow";
import { Icon } from "../components/Icon";
import { TopBar } from "../components/TopBar";
import { TransactionReceipt } from "../components/TransactionReceipt";
import { checkAmount, formatBRL, MAX_CENTS, parseBRL } from "../money";
import { asApiError } from "../useStatement";
import { balanceHidden } from "../storage";

type Mode = "save" | "redeem";

export function ReserveScreen({
  accountId,
  onBack,
  onSettled,
}: {
  accountId: string;
  onBack: () => void;
  onSettled: () => void;
}) {
  const { data, loading, error, reload } = useCreditResource(() =>
    getReserve(accountId),
  );
  const [mode, setMode] = useState<Mode | null>(null);
  const [amount, setAmount] = useState("");
  const [action, setAction] = useState<CreditAction | null>(null);
  const [receipt, setReceipt] = useState<Transaction | null>(null);
  const [checking, setChecking] = useState(false);
  const [notice, setNotice] = useState("");
  const [pending, setPending] = useState(() => hasPendingReserve(accountId));
  const [hidden, setHidden] = useState(balanceHidden);
  const cents = parseBRL(amount);
  const maximum =
    mode === "save"
      ? Math.min(
          data?.availableCents ?? 0,
          MAX_CENTS - (data?.reservedCents ?? 0),
        )
      : Math.min(
          data?.reservedCents ?? 0,
          MAX_CENTS - (data?.availableCents ?? 0),
        );
  const amountError = amount
    ? (checkAmount(cents) ??
      (cents! > maximum
        ? "O valor excede o saldo disponível para esta operação."
        : null))
    : null;

  function open(next: Mode) {
    setMode(next);
    setAmount("");
    setNotice("");
  }

  function prepare() {
    if (
      !mode ||
      !data ||
      cents === null ||
      checkAmount(cents) ||
      cents > maximum
    )
      return;
    const save = mode === "save";
    const title = save ? "Guardar dinheiro" : "Resgatar dinheiro";
    setAction({
      title,
      label: save ? "Confirmar reserva" : "Confirmar resgate",
      operation: {
        type: save ? "RESERVE_SAVE" : "RESERVE_REDEEM",
        amountCents: cents,
      },
      summary: (
        <section className="card stack">
          <h2>{title}</h2>
          <strong className="credit-value">{formatBRL(cents)}</strong>
          <p className="muted">
            {save
              ? "Do saldo disponível para a sua reserva."
              : "Da sua reserva para o saldo disponível."}
          </p>
        </section>
      ),
      run: async (token) => {
        const tx = await (save ? saveReserve : redeemReserve)(
          accountId,
          cents,
          token,
        );
        setReceipt(tx);
        settled();
      },
    });
  }

  function settled() {
    setAction(null);
    setMode(null);
    setAmount("");
    setPending(hasPendingReserve(accountId));
    onSettled();
    void reload();
  }

  async function recover() {
    if (checking) return;
    setChecking(true);
    setNotice("");
    try {
      const tx = await checkPendingReserve(accountId);
      setPending(hasPendingReserve(accountId));
      if (tx) {
        setReceipt(tx);
        settled();
      } else
        setNotice(
          "Ainda não há um comprovante confirmado. Você pode repetir exatamente a operação anterior sem cobrança duplicada.",
        );
    } catch (e) {
      setNotice(asApiError(e).message);
    } finally {
      setChecking(false);
    }
  }

  if (receipt)
    return (
      <TransactionReceipt
        transaction={receipt}
        onBack={() => setReceipt(null)}
      />
    );
  if (action)
    return (
      <CreditConfirmation
        accountId={accountId}
        action={action}
        onCancel={() => {
          setAction(null);
          setPending(hasPendingReserve(accountId));
          void reload();
        }}
        onDone={() => {}}
      />
    );
  return (
    <main className="screen credit-screen reserve-screen">
      <TopBar
        title={
          mode
            ? mode === "save"
              ? "Guardar dinheiro"
              : "Resgatar dinheiro"
            : "Nimbo Reserva"
        }
        onBack={mode ? () => setMode(null) : onBack}
      />
      <CreditLoadState
        loading={loading && !data}
        error={error}
        onRetry={() => void reload()}
      />
      {data && !error && (
        <>
          {!mode ? (
            <>
              <section className="reserve-hero">
                <div className="reserve-hero__content">
                  <span className="reserve-eyebrow">DINHEIRO GUARDADO</span>
                  <strong
                    aria-label={hidden ? "Saldo reservado oculto" : undefined}
                  >
                    {hidden ? "R$ ••••••" : formatBRL(data.reservedCents)}
                  </strong>
                  <small>Seu dinheiro, separado para o futuro.</small>
                </div>
                <button
                  className="reserve-eye"
                  type="button"
                  aria-label={
                    hidden
                      ? "Mostrar saldos da reserva"
                      : "Ocultar saldos da reserva"
                  }
                  onClick={() => setHidden(!hidden)}
                >
                  <Icon name={hidden ? "show" : "hide"} size={19} />
                </button>
                <Mascot
                  mood={data.reservedCents > 0 ? "happy" : "calm"}
                  size={85}
                />
              </section>
              <section className="card stack">
                <div className="section-head">
                  <h2>Disponível na conta</h2>
                  <strong className="reserve-available">
                    {hidden ? "R$ ••••••" : formatBRL(data.availableCents)}
                  </strong>
                </div>
                <div className="reserve-actions">
                  <button
                    className="btn btn--primary"
                    disabled={data.availableCents <= 0 || loading}
                    onClick={() => open("save")}
                  >
                    <Icon name="reserve" size={19} /> Guardar
                  </button>
                  <button
                    className="btn btn--secondary"
                    disabled={data.reservedCents <= 0 || loading}
                    onClick={() => open("redeem")}
                  >
                    <Icon name="receive" size={19} /> Resgatar
                  </button>
                </div>
              </section>
              <section className="card stack reserve-info">
                <div className="section-head">
                  <h2>Um pouco hoje, muito amanhã.</h2>
                </div>
                <p className="muted">
                  Separe o dinheiro que você não quer gastar agora. Ele fica
                  fora do saldo usado para Pix e pagamentos, e você pode
                  resgatar quando quiser.
                </p>
                <p className="hint">Sem rendimento.</p>
              </section>
            </>
          ) : (
            <section className="card stack">
              <h2>
                {mode === "save"
                  ? "Quanto você quer guardar?"
                  : "Quanto você quer resgatar?"}
              </h2>
              <p className="muted">
                Você pode {mode === "save" ? "guardar" : "resgatar"} até{" "}
                <strong>{formatBRL(maximum)}</strong>.
              </p>
              <AmountField
                value={amount}
                onChange={setAmount}
                error={amountError}
              />
              <button
                className="btn btn--text"
                type="button"
                onClick={() => setAmount(formatBRL(maximum))}
              >
                Usar todo o valor disponível
              </button>
              <button
                type="button"
                className="btn btn--primary"
                disabled={loading || !cents || !!amountError}
                onClick={prepare}
              >
                Continuar
              </button>
            </section>
          )}
          {pending && (
            <section className="card stack" role="status">
              <h2>Movimentação pendente</h2>
              <p className="muted">
                Confira o resultado da última operação antes de iniciar outra.
              </p>
              <button
                className="btn btn--secondary"
                disabled={checking}
                onClick={() => void recover()}
              >
                {checking ? "Conferindo…" : "Consultar comprovante"}
              </button>
              {notice && <p className="hint">{notice}</p>}
            </section>
          )}
        </>
      )}
    </main>
  );
}
