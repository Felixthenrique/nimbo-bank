import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  createRandomPixKey,
  listPixKeys,
  registerPixKey,
  removePixKey,
  type ApiError,
  type PixKey,
} from "../api";
import { Mascot } from "../components/Cloud";
import { Icon } from "../components/Icon";
import { KeyInput, confirmedType } from "../components/KeyInput";
import {
  formatPixKey,
  keyTypeLabel,
  parsePixKey,
  type PixKeyType,
} from "../pix";
import { asApiError } from "../useStatement";

export const MAX_KEYS = 5;

interface Props {
  accountId: string;
  temporaryAccess?: boolean;
  onBack: () => void;
}

/** Cadastro das chaves Pix fictícias da conta de teste. */
export function PixKeys({ accountId, temporaryAccess, onBack }: Props) {
  const [keys, setKeys] = useState<PixKey[] | null>(null);
  const [loadError, setLoadError] = useState<ApiError | null>(null);
  const [text, setText] = useState("");
  const [chosenType, setChosenType] = useState<PixKeyType | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      setKeys(await listPixKeys(accountId));
      setLoadError(null);
    } catch (e) {
      setLoadError(asApiError(e));
    }
  }, [accountId]);

  useEffect(() => {
    void load();
  }, [load]);

  const full = (keys?.length ?? 0) >= MAX_KEYS;

  // Envolve cada alteração: bloqueia cliques repetidos e recarrega a lista no fim.
  async function run(action: () => Promise<string>) {
    if (busy) return;
    setBusy(true);
    setFormError(null);
    setNotice(null);
    try {
      setNotice(await action());
    } catch (e) {
      const error = asApiError(e);
      setFormError(
        error.kind === "pix_key_taken"
          ? "Essa chave já está cadastrada, nesta ou em outra conta."
          : error.message,
      );
    } finally {
      setBusy(false);
      void load();
    }
  }

  function register(event: FormEvent) {
    event.preventDefault();
    const parsed = parsePixKey(text, confirmedType(text, chosenType));
    if (!parsed.ok) {
      setFormError(parsed.message);
      return;
    }
    if (parsed.type === "RANDOM") {
      setFormError(
        "Chaves aleatórias são criadas pelo servidor. Use o botão Gerar chave aleatória.",
      );
      return;
    }
    void run(async () => {
      const key = await registerPixKey(accountId, parsed.value, parsed.type);
      setText("");
      setChosenType(null);
      return `Chave ${keyTypeLabel[key.type]} cadastrada.`;
    });
  }

  const generate = () =>
    run(async () => {
      await createRandomPixKey(accountId);
      return "Chave aleatória gerada pelo servidor.";
    });

  const remove = (key: PixKey) =>
    run(async () => {
      await removePixKey(accountId, key.keyId);
      return `Chave ${formatPixKey(key.type, key.value)} removida.`;
    });

  return (
    <main className="screen">
      <header className="topbar">
        <button className="icon-btn" onClick={onBack} aria-label="Voltar">
          <Icon name="back" />
        </button>
        <h1 className="topbar__title">Minhas chaves Pix</h1>
        <span className="icon-btn" aria-hidden="true" />
      </header>

      <p className="alert alert--info">
        {temporaryAccess
          ? "No acesso temporário, use uma chave aleatória."
          : "Use apenas dados fictícios: e-mail de teste, CPF ou celular inventado."}
      </p>

      <section className="card">
        <div className="section-head">
          <h2>Chaves cadastradas</h2>
          {keys && (
            <span className="hint">
              {keys.length} de {MAX_KEYS}
            </span>
          )}
        </div>
        {loadError && (
          <p className="alert alert--error" role="alert">
            Não foi possível carregar as chaves. {loadError.message}
          </p>
        )}
        {!keys && !loadError && <p className="hint">Carregando…</p>}
        {keys?.length === 0 && (
          <div className="empty">
            <Mascot mood="calm" size={72} />
            <p>
              {temporaryAccess
                ? "Nenhuma chave cadastrada. Gere sua chave aleatória."
                : "Nenhuma chave cadastrada. Cadastre uma para receber Pix."}
            </p>
          </div>
        )}
        {keys && keys.length > 0 && (
          <ul className="key-list">
            {keys.map((key) => (
              <KeyRow
                key={key.keyId}
                pixKey={key}
                disabled={busy}
                onRemove={() => remove(key)}
              />
            ))}
          </ul>
        )}
      </section>

      {notice && (
        <p className="alert alert--info" role="status">
          {notice}
        </p>
      )}

      <form className="card stack" onSubmit={register} noValidate>
        <h2 className="card__title">Cadastrar chave</h2>
        {!temporaryAccess && (
          <>
            <KeyInput
              label="Nova chave"
              value={text}
              onChange={(value) => {
                setText(value);
                setFormError(null);
              }}
              chosenType={chosenType}
              onChooseType={setChosenType}
              error={formError}
            />
            <p className="hint">
              Exemplos fictícios: lia@nimbo.test · 123.456.789-09 · +55 11
              90000-0001
            </p>
            <button
              className="btn btn--primary"
              type="submit"
              disabled={busy || full}
            >
              Cadastrar chave
            </button>
          </>
        )}
        {temporaryAccess && formError && (
          <p className="alert alert--error" role="alert">
            {formError}
          </p>
        )}
        <button
          className={`btn ${temporaryAccess ? "btn--primary" : "btn--secondary"}`}
          type="button"
          onClick={generate}
          disabled={busy || full}
        >
          <Icon name="shuffle" size={18} />
          Gerar chave aleatória
        </button>
        {full && (
          <p className="hint">
            Limite de {MAX_KEYS} chaves atingido. Remova uma para cadastrar
            outra.
          </p>
        )}
      </form>
    </main>
  );
}

function KeyRow({
  pixKey,
  disabled,
  onRemove,
}: {
  pixKey: PixKey;
  disabled: boolean;
  onRemove: () => void;
}) {
  const [copied, setCopied] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const shown = formatPixKey(pixKey.type, pixKey.value);

  async function copy() {
    try {
      await navigator.clipboard.writeText(pixKey.value);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      /* sem permissão de área de transferência: a chave continua visível na tela */
    }
  }

  return (
    <li className="key-row">
      <span className="tx__icon">
        <Icon
          name={
            (
              {
                EMAIL: "email",
                CPF: "cpf",
                PHONE: "phone",
                RANDOM: "shuffle",
              } as const
            )[pixKey.type]
          }
          size={18}
        />
      </span>
      <span className="tx__main">
        <span className="tx__title">{keyTypeLabel[pixKey.type]}</span>
        <span className="mono small">{shown}</span>
      </span>
      {confirming ? (
        <span className="key-row__actions">
          <button
            className="btn btn--text danger"
            onClick={onRemove}
            disabled={disabled}
          >
            Remover
          </button>
          <button
            className="btn btn--text"
            onClick={() => setConfirming(false)}
          >
            Cancelar
          </button>
        </span>
      ) : (
        <span className="key-row__actions">
          <button
            className="icon-btn"
            onClick={copy}
            aria-label={`Copiar chave ${shown}`}
          >
            <Icon name={copied ? "check" : "copy"} size={18} />
          </button>
          <button
            className="icon-btn"
            onClick={() => setConfirming(true)}
            disabled={disabled}
            aria-label={`Remover chave ${shown}`}
          >
            <Icon name="trash" size={18} />
          </button>
        </span>
      )}
    </li>
  );
}
