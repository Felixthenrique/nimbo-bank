import { useRef, useState, type ChangeEvent, type FormEvent } from "react";
import { Avatar } from "../components/Avatar";
import { Icon, type IconName } from "../components/Icon";
import { TopBar } from "../components/TopBar";
import { prepareAvatar } from "../profilePhoto";
import { savedProfile, saveProfile, type LocalProfile } from "../storage";

interface Props {
  accountId: string;
  email?: string;
  holderName?: string;
  temporaryAccess?: boolean;
  onBack: () => void;
  onSwitch: () => void;
  onLogout: () => void;
  onSecurity?: () => void;
}

export function Profile({
  accountId,
  email,
  holderName,
  temporaryAccess = false,
  onBack,
  onSwitch,
  onLogout,
  onSecurity,
}: Props) {
  const [profile, setProfile] = useState(() => savedProfile(accountId));
  const [nickname, setNickname] = useState(profile.nickname);
  const [editing, setEditing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");
  const fileInput = useRef<HTMLInputElement>(null);

  function update(next: LocalProfile, feedback: string) {
    if (!saveProfile(accountId, next)) {
      setError("Não foi possível guardar o perfil neste navegador.");
      return;
    }
    setProfile(next);
    setError("");
    setMessage(feedback);
  }

  async function choosePhoto(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    event.target.value = "";
    if (!file || busy) return;
    setBusy(true);
    setError("");
    setMessage("");
    try {
      update(
        { ...profile, avatar: await prepareAvatar(file) },
        "Foto atualizada.",
      );
    } catch (e) {
      setError(
        e instanceof Error ? e.message : "Não foi possível abrir a foto.",
      );
    } finally {
      setBusy(false);
    }
  }

  function rename(event: FormEvent) {
    event.preventDefault();
    update(
      { ...profile, nickname: nickname.trim() },
      "Dados de exibição atualizados.",
    );
    setEditing(false);
  }

  function row(
    icon: IconName,
    label: string,
    detail: string,
    action?: () => void,
  ) {
    return (
      <button
        key={label}
        type="button"
        className="menu-option"
        onClick={action}
        disabled={!action}
      >
        <span className="upcoming__icon">
          <Icon name={icon} size={22} />
        </span>
        <span className="menu-option__text">
          <strong>{label}</strong>
          <small>{detail}</small>
        </span>
        {action ? (
          <Icon name="next" size={18} />
        ) : (
          <span className="badge">Em breve</span>
        )}
      </button>
    );
  }

  return (
    <main className="screen profile-screen">
      <TopBar title="Meu perfil" onBack={onBack} />
      <section className="card profile-card">
        <div className="profile-photo-wrap">
          <Avatar photo={profile.avatar} size={88} />
          <button
            className="profile-photo-edit"
            aria-label="Alterar foto"
            disabled={busy}
            onClick={() => fileInput.current?.click()}
          >
            <Icon name="camera" size={19} />
          </button>
          <input
            ref={fileInput}
            type="file"
            accept="image/jpeg,image/png,image/webp"
            hidden
            onChange={choosePhoto}
          />
        </div>
        <h2 className="profile-name">
          {profile.nickname || holderName || "Conta de teste"}
        </h2>
        {profile.nickname && <p className="small muted">{holderName}</p>}
        <p className="hint">
          {temporaryAccess
            ? "Demonstração temporária · Nimbo"
            : "Conta de teste · Nimbo"}
        </p>
        {email && <p className="small muted mono">{email}</p>}
        {profile.avatar && (
          <button
            className="btn btn--text"
            onClick={() =>
              update({ ...profile, avatar: null }, "Foto removida.")
            }
            disabled={busy}
          >
            Remover foto
          </button>
        )}
        <p className="hint center">A foto fica apenas neste navegador.</p>
      </section>
      {message && (
        <p role="status" className="alert alert--info">
          {message}
        </p>
      )}
      {error && (
        <p role="alert" className="alert alert--error">
          {error}
        </p>
      )}
      <section className="card menu-options" aria-label="Dados e segurança">
        <h2>Minha conta</h2>
        {row("edit", "Editar dados", "Personalize o apelido de exibição.", () =>
          setEditing((v) => !v),
        )}
        {editing && (
          <form className="stack" onSubmit={rename}>
            <label className="field">
              <span className="field__label">Apelido (opcional)</span>
              <input
                className="input"
                value={nickname}
                onChange={(e) => setNickname(e.target.value)}
                maxLength={40}
                placeholder="Como você quer ser chamado?"
              />
            </label>
            <p className="hint">
              O apelido não altera o titular exibido em transferências.
            </p>
            <button className="btn btn--primary" type="submit">
              Salvar dados
            </button>
          </form>
        )}
        {row(
          "shield",
          "Segurança",
          "Senha de movimentação e biometria.",
          onSecurity,
        )}
      </section>
      <section className="card menu-options" aria-label="Gerenciar conta">
        <h2>Gerenciar conta</h2>
        {temporaryAccess ? (
          row(
            "logout",
            "Encerrar demonstração",
            "Esta conta temporária não poderá ser reaberta.",
            onLogout,
          )
        ) : (
          <>
            {row(
              "transfer",
              "Trocar conta",
              "Encerra esta sessão e volta para o login.",
              onSwitch,
            )}
            {row(
              "logout",
              "Sair",
              "Encerra a sessão neste navegador.",
              onLogout,
            )}
          </>
        )}
      </section>
      <p className="hint center">
        {temporaryAccess
          ? "Esta conta não possui e-mail de login nem senha. Ao encerrar a demonstração, você poderá criar outra conta."
          : "Para entrar, use seu e-mail e senha."}
      </p>
    </main>
  );
}
