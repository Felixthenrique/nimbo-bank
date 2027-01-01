import { savedProfile } from "../storage";
import { Avatar } from "./Avatar";
import { Logo } from "./Cloud";

/** Marca e perfil persistentes nas quatro áreas principais do Nimbo. */
export function BrandBar({
  accountId,
  onProfile,
}: {
  accountId: string;
  onProfile: () => void;
}) {
  return (
    <header className="topbar home__bar">
      <span className="topbar__brand">
        <Logo size={36} />
        <span className="brand-name">Nimbo</span>
      </span>
      <button
        className="profile-avatar"
        onClick={onProfile}
        aria-label="Abrir perfil"
      >
        <Avatar photo={savedProfile(accountId).avatar} />
      </button>
    </header>
  );
}
