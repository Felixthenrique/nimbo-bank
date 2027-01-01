import { useState } from "react";
import type { ApiError, Statement, Transaction } from "../api";
import { Mascot } from "../components/Cloud";
import { BrandBar } from "../components/BrandBar";
import { BalanceCard } from "../components/BalanceCard";
import { TransactionReceipt } from "../components/TransactionReceipt";
import { Icon, type IconName } from "../components/Icon";
import { TransactionList } from "../components/TransactionList";
import { balanceHidden, saveBalanceHidden, savedProfile } from "../storage";

export type HomeTarget =
  | "pix"
  | "transfer"
  | "receive"
  | "statement"
  | "credit-card"
  | "loan"
  | "score"
  | "reserve";

interface Props {
  accountId: string;
  guestExpiresAt?: string;
  statement: Statement | null;
  error: ApiError | null;
  loading: boolean;
  updatedAt: Date | null;
  onRefresh: () => void;
  onNavigate: (target: HomeTarget) => void;
  onProfile: () => void;
}

// O saque não aparece na interface: sem dinheiro físico, ele não faz sentido aqui.
// A regra continua no backend (POST /accounts/{id}/withdrawals).
const actions: { target: HomeTarget; label: string; icon: IconName }[] = [
  { target: "pix", label: "Pix", icon: "pix" },
  { target: "transfer", label: "Transferir", icon: "send" },
  { target: "receive", label: "Receber", icon: "receive" },
];

const products: {
  title: string;
  subtitle: string;
  icon: IconName;
  target: HomeTarget;
}[] = [
  {
    title: "Cartão de crédito",
    subtitle: "Limite, compras e faturas",
    icon: "card",
    target: "credit-card",
  },
  {
    title: "Empréstimo",
    subtitle: "Simule e acompanhe suas parcelas",
    icon: "loan",
    target: "loan",
  },
  {
    title: "Nimbo Reserva",
    subtitle: "Guarde dinheiro do seu jeito",
    icon: "reserve",
    target: "reserve",
  },
  {
    title: "Nimbo Score",
    subtitle: "Conheça seu perfil de crédito",
    icon: "score",
    target: "score",
  },
];

const RECENT = 4;

export function Home({
  accountId,
  guestExpiresAt,
  statement,
  error,
  loading,
  updatedAt,
  onRefresh,
  onNavigate,
  onProfile,
}: Props) {
  const [receipt, setReceipt] = useState<Transaction | null>(null);
  const [hidden, setHidden] = useState(balanceHidden);

  function toggleHidden() {
    saveBalanceHidden(!hidden);
    setHidden(!hidden);
  }

  const recent = statement?.transactions.slice(-RECENT) ?? [];
  const profile = savedProfile(accountId);
  const firstName = (profile.nickname || statement?.holderName)?.split(" ")[0];
  if (receipt)
    return (
      <TransactionReceipt
        transaction={receipt}
        onBack={() => setReceipt(null)}
      />
    );

  return (
    <main className="screen home">
      <BrandBar accountId={accountId} onProfile={onProfile} />

      <div className="greeting">
        <h1>{firstName ? `Olá, ${firstName}` : "Olá"}</h1>
        <span className="demo-pill">
          {guestExpiresAt
            ? `Temporária · até ${new Date(guestExpiresAt).toLocaleTimeString("pt-BR", { hour: "2-digit", minute: "2-digit" })}`
            : "Conta de teste"}
        </span>
      </div>

      <div className="home__overview">
        <BalanceCard
          cents={statement?.balanceCents}
          hidden={hidden}
          onToggle={toggleHidden}
          loading={loading}
          updatedAt={updatedAt}
          onRefresh={onRefresh}
        />

        {error && (
          <p className="alert alert--error" role="alert">
            Não foi possível carregar o saldo. {error.message}
          </p>
        )}

        <nav className="actions" aria-label="Operações">
          {actions.map((a) => (
            <button
              key={a.target}
              className="action"
              onClick={() => onNavigate(a.target)}
              disabled={!statement}
            >
              <span className="action__icon">
                <Icon name={a.icon} />
              </span>
              {a.label}
            </button>
          ))}
        </nav>
      </div>

      <section className="card home__recent" aria-labelledby="recent-title">
        <div className="section-head">
          <h2 id="recent-title">Últimas movimentações</h2>
          {recent.length > 0 && (
            <button
              className="btn btn--text text-link"
              onClick={() => onNavigate("statement")}
            >
              Ver extrato
            </button>
          )}
        </div>
        {!statement && (
          <p className="hint" role="status">
            {error
              ? "Movimentações indisponíveis."
              : "Carregando movimentações…"}
          </p>
        )}
        {statement && recent.length === 0 && (
          <div className="empty empty--inline">
            <Mascot mood="calm" size={56} />
            <div>
              <p>Nenhuma movimentação ainda.</p>
              <button
                className="btn btn--text"
                onClick={() => onNavigate("receive")}
              >
                Receber Pix
              </button>
            </div>
          </div>
        )}
        {recent.length > 0 && (
          <TransactionList items={recent} onSelect={setReceipt} />
        )}
      </section>

      <section
        className="card menu-options home__products"
        aria-labelledby="products-title"
      >
        <div className="section-head">
          <h2 id="products-title">Para você</h2>
        </div>
        {products.map((product) => (
          <button
            className="menu-option"
            key={product.target}
            onClick={() => onNavigate(product.target)}
          >
            <span className="upcoming__icon">
              <Icon name={product.icon} />
            </span>
            <span className="menu-option__text">
              <strong>{product.title}</strong>
              <small>{product.subtitle}</small>
            </span>
            <Icon name="next" size={18} />
          </button>
        ))}
      </section>
    </main>
  );
}
