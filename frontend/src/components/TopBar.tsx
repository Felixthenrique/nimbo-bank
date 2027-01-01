import { Icon } from "./Icon";

/** Barra das telas internas: voltar, título centralizado e um espaço para equilibrar. */
export function TopBar({
  title,
  onBack,
  disabled,
}: {
  title: string;
  onBack: () => void;
  disabled?: boolean;
}) {
  return (
    <header className="topbar">
      <button
        className="icon-btn"
        onClick={onBack}
        disabled={disabled}
        aria-label="Voltar"
      >
        <Icon name="back" />
      </button>
      <h1 className="topbar__title">{title}</h1>
      <span className="icon-btn" aria-hidden="true" />
    </header>
  );
}
