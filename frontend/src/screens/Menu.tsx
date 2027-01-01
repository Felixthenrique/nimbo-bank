import { Icon, type IconName } from "../components/Icon";
import { TopBar } from "../components/TopBar";
import { TabHeading } from "../components/TabHeading";
import { BrandBar } from "../components/BrandBar";
import { Avatar } from "../components/Avatar";
import { savedProfile } from "../storage";
import type { View } from "../App";

const sections: {
  label: string;
  items: { target: View; label: string; description: string; icon: IconName }[];
}[] = [
  {
    label: "Minha conta",
    items: [
      {
        target: "security",
        label: "Segurança",
        description: "PIN de movimentação e biometria",
        icon: "shield",
      },
    ],
  },
  {
    label: "Pix",
    items: [
      {
        target: "keys",
        label: "Minhas chaves",
        description: "Cadastre e gerencie suas chaves",
        icon: "key",
      },
      {
        target: "receive",
        label: "Receber com QR Code",
        description: "Gere um código para receber",
        icon: "qr",
      },
    ],
  },
  {
    label: "Minha vida financeira",
    items: [
      {
        target: "reserve",
        label: "Nimbo Reserva",
        description: "Acompanhe seu dinheiro guardado",
        icon: "reserve",
      },
      {
        target: "score",
        label: "Nimbo Score",
        description: "Consulte seu perfil de crédito",
        icon: "score",
      },
    ],
  },
];

export function Menu({
  onBack,
  onOpen,
  accountId,
  holderName,
  onProfile,
}: {
  onBack: () => void;
  onOpen: (view: View) => void;
  accountId?: string;
  holderName?: string;
  onProfile?: () => void;
}) {
  const profile = accountId ? savedProfile(accountId) : undefined;
  return (
    <main className="screen menu-screen">
      {accountId && onProfile && (
        <BrandBar accountId={accountId} onProfile={onProfile} />
      )}
      {onProfile ? (
        <TabHeading title="Menu" />
      ) : (
        <TopBar title="Menu" onBack={onBack} />
      )}
      <button className="menu-profile" onClick={() => onOpen("profile")}>
        <Avatar photo={profile?.avatar ?? null} size={50} />
        <span className="menu-option__text">
          <strong>{profile?.nickname || holderName || "Meu perfil"}</strong>
          <small>Meu perfil e configurações</small>
        </span>
        <Icon name="next" size={20} />
      </button>
      <div className="menu-groups">
        {sections.map((section) => (
          <section
            className="menu-group"
            key={section.label}
            aria-label={section.label}
          >
            <h2>{section.label}</h2>
            <div className="card menu-options">
              {section.items.map((item) => (
                <button
                  key={item.target}
                  className="menu-option"
                  onClick={() => onOpen(item.target)}
                >
                  <span className="upcoming__icon">
                    <Icon name={item.icon} size={22} />
                  </span>
                  <span className="menu-option__text">
                    <strong>{item.label}</strong>
                    <small>{item.description}</small>
                  </span>
                  <Icon name="next" size={18} />
                </button>
              ))}
            </div>
          </section>
        ))}
      </div>
    </main>
  );
}
