import { getCreditCard, getCreditProfile } from "../api";
import { Icon } from "../components/Icon";
import { BrandBar } from "../components/BrandBar";
import { TabHeading } from "../components/TabHeading";
import { TopBar } from "../components/TopBar";
import { formatBRL } from "../money";
import { useCreditResource } from "../components/CreditFlow";
import type { View } from "../App";

export function CreditHub({
  accountId,
  onBack,
  onOpen,
  onProfile,
}: {
  accountId: string;
  onBack: () => void;
  onOpen: (view: View) => void;
  onProfile?: () => void;
}) {
  const { data: profile } = useCreditResource(() =>
    getCreditProfile(accountId),
  );
  const { data: card } = useCreditResource(() => getCreditCard(accountId));
  const limit = card?.issued
    ? card.availableLimitCents
    : card && profile
      ? profile.starterLimitCents
      : null;
  const score = profile?.score;
  return (
    <main className="screen credit-screen credit-hub">
      {onProfile && <BrandBar accountId={accountId} onProfile={onProfile} />}
      {onProfile ? (
        <TabHeading title="Crédito" />
      ) : (
        <TopBar title="Crédito" onBack={onBack} />
      )}
      <section className="credit-overview" aria-label="Produtos de crédito">
        <button
          className="credit-product credit-product--card"
          onClick={() => onOpen("credit-card")}
        >
          <span className="credit-product__head">
            <Icon name="card" size={24} />
            <span>Cartão de crédito</span>
            <Icon name="next" size={18} />
          </span>
          {limit !== null && limit !== undefined ? (
            <span className="credit-product__amount">
              <small>
                {card?.issued ? "Limite disponível" : "Limite inicial"}
              </small>
              <strong>{formatBRL(limit)}</strong>
            </span>
          ) : (
            <span className="credit-product__amount">
              <strong>Seu cartão Nimbo</strong>
            </span>
          )}
          {card?.issued &&
            card.totalLimitCents !== null &&
            card.availableLimitCents !== null &&
            card.totalLimitCents > 0 && (
              <span className="credit-product__track" aria-hidden="true">
                <span
                  style={{
                    width: `${Math.max(0, Math.min(100, (card.availableLimitCents / card.totalLimitCents) * 100))}%`,
                  }}
                />
              </span>
            )}
          <span className="credit-product__footer">
            {card?.issued ? "Ver cartão e faturas" : "Conhecer meu cartão"}
            <Icon name="next" size={16} />
          </span>
        </button>
        <button
          className="credit-product credit-product--loan"
          onClick={() => onOpen("loan")}
        >
          <span className="credit-product__head">
            <Icon name="loan" size={23} />
            <span>Empréstimo</span>
            <Icon name="next" size={18} />
          </span>
          <span className="credit-product__amount">
            <small>Em até 12 meses</small>
            <strong>
              {profile
                ? formatBRL(profile.maximumLoan12MonthsCents)
                : "Simular"}
            </strong>
          </span>
          <span className="credit-product__footer">
            Simular empréstimo
            <Icon name="next" size={16} />
          </span>
        </button>
        <button
          className="credit-product credit-product--score"
          onClick={() => onOpen("score")}
        >
          <span className="credit-product__head">
            <Icon name="score" size={23} />
            <span>Nimbo Score</span>
            <Icon name="next" size={18} />
          </span>
          {score !== undefined ? (
            <>
              <span className="credit-product__amount">
                <small>Seu score</small>
                <strong>
                  {score}
                  <span className="credit-product__denominator"> / 1000</span>
                </strong>
              </span>
              <span className="credit-product__track" aria-hidden="true">
                <span
                  style={{
                    width: `${Math.max(0, Math.min(100, score / 10))}%`,
                  }}
                />
              </span>
            </>
          ) : (
            <span className="credit-product__amount">
              <strong>Seu perfil</strong>
            </span>
          )}
          <span className="credit-product__footer">
            Ver meu score
            <Icon name="next" size={16} />
          </span>
        </button>
      </section>
    </main>
  );
}
