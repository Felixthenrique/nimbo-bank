import { Icon, type IconName } from "./Icon";
import { Logo } from "./Cloud";
import { Avatar } from "./Avatar";
import { savedProfile } from "../storage";

export type MainTab = "home" | "pix" | "credit" | "statement" | "menu";

const tabs: { target: MainTab; label: string; icon: IconName }[] = [
  { target: "home", label: "Início", icon: "home" },
  { target: "pix", label: "Pix", icon: "pix" },
  { target: "credit", label: "Crédito", icon: "card" },
  { target: "statement", label: "Extrato", icon: "statement" },
  { target: "menu", label: "Menu", icon: "menu" },
];

export function BottomNav({
  active,
  onNavigate,
  accountId,
  onProfile,
}: {
  active: MainTab;
  onNavigate: (tab: MainTab) => void;
  accountId?: string;
  onProfile?: () => void;
}) {
  return (
    <header className="bottom-nav">
      <span className="desktop-nav__brand" aria-hidden="true">
        <Logo size={38} />
        <span className="brand-name">Nimbo</span>
      </span>
      <nav className="desktop-nav__tabs" aria-label="Navegação principal">
        {tabs.map(({ target, label, icon }) => (
          <button
            key={target}
            type="button"
            className={`bottom-nav__item ${active === target ? "is-active" : ""}`}
            onClick={() => onNavigate(target)}
            aria-label={`Ir para ${label}`}
            aria-current={active === target ? "page" : undefined}
          >
            <span className="bottom-nav__icon">
              <Icon name={icon} size={22} />
            </span>
            <span>{label}</span>
          </button>
        ))}
      </nav>
      {accountId && onProfile && (
        <button
          className="desktop-nav__profile profile-avatar"
          onClick={onProfile}
          aria-label="Abrir meu perfil"
        >
          <Avatar photo={savedProfile(accountId).avatar} size={42} />
        </button>
      )}
    </header>
  );
}
