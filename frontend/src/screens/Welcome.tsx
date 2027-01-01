import { useState, type FormEvent } from "react";
import { login, register, startGuestSession, type SessionUser } from "../api";
import { Logo, Mascot } from "../components/Cloud";
import { Icon } from "../components/Icon";
import {
  emailFromName,
  emailProblem,
  nameProblem,
  normalizeEmail,
  normalizeName,
  passwordProblem,
} from "../credentials";
import { asApiError } from "../useStatement";

interface Props {
  notice: string | null;
  onSignedIn: (user: SessionUser) => void;
}

type Mode = "login" | "register";
type Field = "name" | "email" | "password" | "confirmation";

/** Entrada do app: login com e-mail fictício e senha, ou criação de uma conta de teste. */
export function Welcome({ notice, onSignedIn }: Props) {
  const [mode, setMode] = useState<Mode>("login");
  const [name, setName] = useState("");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [emailEdited, setEmailEdited] = useState(false);
  const [showPassword, setShowPassword] = useState(false);
  const [showConfirmation, setShowConfirmation] = useState(false);
  const [busy, setBusy] = useState(false);
  const [guestBusy, setGuestBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [problems, setProblems] = useState<Partial<Record<Field, string>>>({});

  function switchTo(next: Mode) {
    if (busy) return;
    setMode(next);
    setShowPassword(false);
    setShowConfirmation(false);
    if (next === "register" && mode !== "register") {
      setEmailEdited(false);
      setEmail(emailFromName(name));
    }
    setError(null);
    setProblems({});
    // A senha nunca passa de um formulário para o outro.
    setPassword("");
    setConfirmation("");
  }

  // Bloqueia envios repetidos e mostra o erro da API sem dizer se o e-mail tem cadastro.
  async function run(action: () => Promise<SessionUser>, guest = false) {
    if (busy) return;
    setBusy(true);
    setGuestBusy(guest);
    setError(null);
    try {
      const user = await action();
      setPassword("");
      setConfirmation("");
      onSignedIn(user);
    } catch (e) {
      setError(asApiError(e).message);
      setBusy(false);
      setGuestBusy(false);
    }
  }

  function submitLogin(event: FormEvent) {
    event.preventDefault();
    const found: Partial<Record<Field, string>> = {};
    if (!email.trim()) found.email = "Informe o e-mail da conta de teste.";
    if (!password) found.password = "Informe a senha.";
    setProblems(found);
    if (Object.keys(found).length) return;
    void run(() => login(normalizeEmail(email), password));
  }

  function submitRegister(event: FormEvent) {
    event.preventDefault();
    const found: Partial<Record<Field, string>> = {};
    const nameIssue = nameProblem(name);
    const emailIssue = emailProblem(email);
    const passwordIssue = passwordProblem(password, email);
    if (nameIssue) found.name = nameIssue;
    if (emailIssue) found.email = emailIssue;
    if (passwordIssue) found.password = passwordIssue;
    if (!passwordIssue && password !== confirmation)
      found.confirmation = "As duas senhas não são iguais.";
    setProblems(found);
    if (Object.keys(found).length) return;
    void run(() =>
      register({
        email: normalizeEmail(email),
        holderName: normalizeName(name),
        password,
        passwordConfirmation: confirmation,
      }),
    );
  }

  const registering = mode === "register";

  return (
    <main
      className={`screen welcome ${registering ? "welcome--register" : "welcome--login"}`}
    >
      <header className="welcome__brand">
        <Logo size={44} />
        <span className="brand-name">Nimbo</span>
      </header>

      <section className="welcome__hero">
        <h1>{registering ? "Crie sua conta" : "Bem-vindo ao Nimbo"}</h1>
        <p className="muted">
          {registering
            ? "Comece em poucos passos."
            : "Seu banco leve, para testar sem medo."}
        </p>
        {!registering && <Mascot mood={busy ? "busy" : "happy"} size={148} />}
      </section>

      <div className="welcome__access">
        {notice && (
          <p className="alert alert--info" role="status">
            {notice}
          </p>
        )}

        {!registering && (
          <section className="guest-entry" aria-label="Acesso temporário">
            <button
              className="btn btn--primary guest-entry__button"
              type="button"
              disabled={busy}
              onClick={() => void run(startGuestSession, true)}
            >
              {guestBusy
                ? "Preparando sua conta…"
                : "Experimentar sem cadastro"}
            </button>
            <p className="hint center">Demonstração individual · 30 minutos</p>
            <span className="guest-entry__divider">ou entre com sua conta</span>
          </section>
        )}

        <div
          className="auth-switch"
          role="group"
          aria-label="Escolha como continuar"
        >
          <button
            type="button"
            className={`chip chip--light${registering ? "" : " is-selected"}`}
            aria-pressed={!registering}
            onClick={() => switchTo("login")}
          >
            Entrar
          </button>
          <button
            type="button"
            className={`chip chip--light${registering ? " is-selected" : ""}`}
            aria-pressed={registering}
            onClick={() => switchTo("register")}
          >
            Criar conta de teste
          </button>
        </div>

        <form
          className="card stack auth-form"
          onSubmit={registering ? submitRegister : submitLogin}
          noValidate
        >
          {registering && (
            <>
              <p className="alert alert--info small">
                Use um nome fictício e uma senha exclusiva. O e-mail{" "}
                <strong>@nimbo.com</strong> é interno. Nenhuma mensagem é
                enviada.
              </p>
              <label className="field">
                <span className="field__label">Nome</span>
                <span className="auth-input">
                  <Icon name="user" size={19} />
                  <input
                    className={`input${problems.name ? " is-invalid" : ""}`}
                    value={name}
                    onChange={(e) => {
                      const next = e.target.value;
                      setName(next);
                      if (!emailEdited) setEmail(emailFromName(next));
                    }}
                    maxLength={80}
                    autoComplete="off"
                    placeholder="Lia Cirro"
                    aria-invalid={Boolean(problems.name)}
                  />
                </span>
                {problems.name && (
                  <span className="field__error">{problems.name}</span>
                )}
              </label>
            </>
          )}
          <label className="field">
            <span className="field__label">E-mail</span>
            <span className="auth-input">
              <Icon name="email" size={19} />
              <input
                className={`input${problems.email ? " is-invalid" : ""}`}
                type="email"
                inputMode="email"
                value={email}
                onChange={(e) => {
                  setEmail(e.target.value);
                  if (registering)
                    setEmailEdited(Boolean(e.target.value.trim()));
                }}
                maxLength={80}
                autoComplete="username"
                autoCapitalize="none"
                spellCheck={false}
                placeholder="nome@nimbo.com"
                aria-invalid={Boolean(problems.email)}
              />
            </span>
            {registering && (
              <span className="hint">
                Pode ajustar o endereço caso já esteja em uso.
              </span>
            )}
            {problems.email && (
              <span className="field__error">{problems.email}</span>
            )}
          </label>
          <label className="field">
            <span className="field__label">Senha de acesso</span>
            <span className="password-field auth-input">
              <Icon name="lock" size={19} />
              <input
                className={`input${problems.password ? " is-invalid" : ""}`}
                type={showPassword ? "text" : "password"}
                placeholder="Digite sua senha"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                maxLength={128}
                autoComplete={registering ? "new-password" : "current-password"}
                aria-invalid={Boolean(problems.password)}
                aria-label="Senha de acesso"
              />
              <button
                type="button"
                className="password-field__toggle"
                aria-label={showPassword ? "Ocultar senha" : "Mostrar senha"}
                aria-pressed={showPassword}
                onClick={() => setShowPassword((visible) => !visible)}
              >
                <Icon name={showPassword ? "hide" : "show"} size={21} />
              </button>
            </span>
            {problems.password && (
              <span className="field__error">{problems.password}</span>
            )}
          </label>
          {registering && (
            <>
              <label className="field">
                <span className="field__label">Repita a senha</span>
                <span className="password-field auth-input">
                  <Icon name="lock" size={19} />
                  <input
                    className={`input${problems.confirmation ? " is-invalid" : ""}`}
                    type={showConfirmation ? "text" : "password"}
                    placeholder="Repita sua senha"
                    value={confirmation}
                    onChange={(e) => setConfirmation(e.target.value)}
                    maxLength={128}
                    autoComplete="new-password"
                    aria-invalid={Boolean(problems.confirmation)}
                    aria-label="Repita a senha"
                  />
                  <button
                    type="button"
                    className="password-field__toggle"
                    aria-label={
                      showConfirmation
                        ? "Ocultar confirmação"
                        : "Mostrar confirmação"
                    }
                    aria-pressed={showConfirmation}
                    onClick={() => setShowConfirmation((visible) => !visible)}
                  >
                    <Icon name={showConfirmation ? "hide" : "show"} size={21} />
                  </button>
                </span>
                {problems.confirmation && (
                  <span className="field__error">{problems.confirmation}</span>
                )}
              </label>
              <p className="hint">
                De 8 a 16 caracteres. O PIN de movimentação é separado.
              </p>
            </>
          )}

          {error && (
            <p className="alert alert--error" role="alert">
              {error}
            </p>
          )}

          <button
            className={`btn ${registering ? "btn--primary" : "btn--secondary"}`}
            type="submit"
            disabled={busy}
          >
            {busy && !guestBusy
              ? "Conectando…"
              : registering
                ? "Criar conta e entrar"
                : "Entrar"}
          </button>
          {!registering && (
            <p className="hint center">
              Esqueceu a senha? Crie outra conta de teste.
            </p>
          )}
        </form>
      </div>

      <footer className="disclaimer">
        Ambiente de simulação. Não use dados pessoais nem senhas reais.
      </footer>
    </main>
  );
}
