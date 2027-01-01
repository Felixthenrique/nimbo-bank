import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  changePin,
  deviceRegistrationOptions,
  getSecurity,
  registerDevice,
  removeDevice,
  type SecurityStatus,
} from "../api";
import { Icon } from "../components/Icon";
import { PinInput, pinProblem } from "../components/PinInput";
import { PinSetup } from "../components/PinSetup";
import { TopBar } from "../components/TopBar";
import { formatDateTime } from "../format";
import { asApiError } from "../useStatement";
import {
  createDeviceCredential,
  deviceSupport,
  type DeviceSupport,
} from "../webauthn";

/** Perfil > Segurança: cadastro e troca do PIN de movimentação e da biometria do aparelho. */
export function Security({
  accountId,
  onBack,
}: {
  accountId: string;
  onBack: () => void;
}) {
  const [status, setStatus] = useState<SecurityStatus | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [support, setSupport] = useState<DeviceSupport | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  async function load() {
    setLoadError(null);
    try {
      const next = await getSecurity(accountId);
      setStatus(next);
      setSupport(
        next.device.enabled ? await deviceSupport(next.device.rpId) : null,
      );
    } catch (e) {
      setLoadError(asApiError(e).message);
    }
  }

  useEffect(() => {
    void load();
  }, [accountId]);

  return (
    <main className="screen security-screen">
      <TopBar title="Segurança" onBack={onBack} />
      {message && (
        <p className="alert alert--info" role="status">
          {message}
        </p>
      )}
      {loadError && (
        <div className="stack">
          <p className="alert alert--error" role="alert">
            {loadError}
          </p>
          <button className="btn btn--secondary" onClick={() => void load()}>
            Tentar de novo
          </button>
        </div>
      )}
      {!status && !loadError && (
        <div className="empty" role="status">
          <span className="spinner" aria-hidden="true" />
          <p>Carregando…</p>
        </div>
      )}
      {status && (
        <>
          <section className="card stack" aria-labelledby="pin-title">
            <h2 id="pin-title" className="card__title">
              PIN de movimentação
            </h2>
            {status.pinConfigured ? (
              <PinSettings
                accountId={accountId}
                status={status}
                onChanged={(next, text) => {
                  setStatus(next);
                  setMessage(text);
                }}
              />
            ) : (
              <>
                <p className="muted">
                  Cadastre um PIN exclusivo de 6 dígitos para autorizar
                  movimentações.
                </p>
                <PinSetup
                  accountId={accountId}
                  onDone={(next) => {
                    setStatus(next);
                    setMessage("PIN criado com sucesso.");
                  }}
                />
              </>
            )}
          </section>
          <section className="card stack" aria-labelledby="device-title">
            <h2 id="device-title" className="card__title">
              Biometria do aparelho
            </h2>
            <DeviceSettings
              accountId={accountId}
              status={status}
              support={support}
              onChanged={(text) => {
                setMessage(text);
                void load();
              }}
            />
          </section>
        </>
      )}
    </main>
  );
}

function PinSettings({
  accountId,
  status,
  onChanged,
}: {
  accountId: string;
  status: SecurityStatus;
  onChanged: (status: SecurityStatus, message: string) => void;
}) {
  const [open, setOpen] = useState(false);
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (inFlight.current) return;
    const problem =
      (current.length !== 6 ? "Digite os 6 dígitos do PIN atual." : null) ??
      pinProblem(next) ??
      (next !== confirmation ? "Os dois PINs novos não são iguais." : null);
    if (problem) {
      setError(problem);
      return;
    }
    inFlight.current = true;
    setBusy(true);
    setError(null);
    try {
      const updated = await changePin(accountId, current, next, confirmation);
      setOpen(false);
      onChanged(updated, "PIN alterado.");
    } catch (e) {
      setError(asApiError(e).message);
    } finally {
      setCurrent("");
      setNext("");
      setConfirmation("");
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <>
      <p className="security-state">
        <Icon name="shield" size={20} />
        <span>
          {status.pinLocked
            ? "PIN bloqueado temporariamente por tentativas erradas."
            : "PIN cadastrado."}
        </span>
      </p>
      {!open ? (
        <button className="btn btn--secondary" onClick={() => setOpen(true)}>
          Alterar PIN
        </button>
      ) : (
        <form className="stack" onSubmit={submit} noValidate>
          <PinInput
            label="PIN atual"
            value={current}
            onChange={setCurrent}
            disabled={busy}
            autoFocus
          />
          <PinInput
            label="Novo PIN"
            value={next}
            onChange={setNext}
            disabled={busy}
          />
          <PinInput
            label="Repita o novo PIN"
            value={confirmation}
            onChange={setConfirmation}
            error={error}
            disabled={busy}
          />
          <button className="btn btn--primary" type="submit" disabled={busy}>
            {busy ? "Salvando…" : "Salvar novo PIN"}
          </button>
          <button
            type="button"
            className="btn btn--ghost"
            onClick={() => setOpen(false)}
            disabled={busy}
          >
            Cancelar
          </button>
        </form>
      )}
      <p className="hint">
        Esqueceu o PIN? A recuperação não está disponível. Crie uma nova conta.
      </p>
    </>
  );
}

function DeviceSettings({
  accountId,
  status,
  support,
  onChanged,
}: {
  accountId: string;
  status: SecurityStatus;
  support: DeviceSupport | null;
  onChanged: (message: string) => void;
}) {
  const [mode, setMode] = useState<"idle" | "register" | { remove: string }>(
    "idle",
  );
  const [pin, setPin] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);
  const devices = status.device.credentials;

  if (!status.device.enabled) {
    return (
      <p className="muted">
        A confirmação pelo aparelho está desativada neste servidor. Use o PIN.
      </p>
    );
  }
  if (!status.pinConfigured) {
    return (
      <p className="muted">
        Cadastre o PIN primeiro. Ele é pedido para ativar a biometria.
      </p>
    );
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (inFlight.current || mode === "idle") return;
    if (pin.length !== 6) {
      setError("Digite os 6 dígitos do PIN.");
      return;
    }
    inFlight.current = true;
    setBusy(true);
    setError(null);
    try {
      if (mode === "register") {
        const options = await deviceRegistrationOptions(accountId, pin);
        const result = await createDeviceCredential(options.publicKey);
        if (!result.ok) {
          setError(
            result.cancelled
              ? "Cadastro cancelado no aparelho. Nada foi alterado."
              : "O aparelho não conseguiu criar a credencial. Nada foi alterado.",
          );
          return;
        }
        await registerDevice(accountId, options.requestId, result.credential);
        setMode("idle");
        onChanged(
          'Aparelho cadastrado. No Pix, toque em "Usar biometria do aparelho".',
        );
      } else {
        await removeDevice(accountId, mode.remove, pin);
        setMode("idle");
        onChanged("Aparelho removido. A confirmação volta a ser só pelo PIN.");
      }
    } catch (e) {
      setError(asApiError(e).message);
    } finally {
      setPin("");
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <>
      <p className="muted">
        Confirme Pix com Face ID, digital ou o bloqueio de tela, quando o
        aparelho permitir. A biometria fica no aparelho; o Nimbo recebe só uma
        assinatura, conferida pelo servidor.
      </p>
      {devices.length > 0 && (
        <ul className="device-list">
          {devices.map((d) => (
            <li key={d.credentialId}>
              <span>
                <strong>Aparelho cadastrado</strong>
                <small className="muted">
                  desde {formatDateTime(d.createdAt)}
                </small>
              </span>
              <button
                className="btn btn--text"
                onClick={() => {
                  setMode({ remove: d.credentialId });
                  setError(null);
                }}
                disabled={busy}
              >
                Remover
              </button>
            </li>
          ))}
        </ul>
      )}
      {support && !support.ok && (
        <p className="alert alert--info">{support.message}</p>
      )}
      {support?.ok && mode === "idle" && (
        <button
          className="btn btn--secondary"
          onClick={() => {
            setMode("register");
            setError(null);
          }}
        >
          <Icon name="shield" size={18} />
          Usar biometria do aparelho
        </button>
      )}
      {mode !== "idle" && (
        <form className="stack" onSubmit={submit} noValidate>
          <PinInput
            label={
              mode === "register"
                ? "Confirme o PIN para cadastrar este aparelho"
                : "Confirme o PIN para remover o aparelho"
            }
            value={pin}
            onChange={setPin}
            error={error}
            disabled={busy}
            autoFocus
          />
          {mode === "register" && (
            <p className="hint">
              O sistema pode pedir Face ID, digital ou o PIN/senha do próprio
              aparelho.
            </p>
          )}
          <button className="btn btn--primary" type="submit" disabled={busy}>
            {busy
              ? "Aguarde…"
              : mode === "register"
                ? "Cadastrar este aparelho"
                : "Remover aparelho"}
          </button>
          <button
            type="button"
            className="btn btn--ghost"
            onClick={() => setMode("idle")}
            disabled={busy}
          >
            Cancelar
          </button>
        </form>
      )}
      <p className="hint">
        A biometria depende do suporte do seu aparelho. Você pode usar o PIN
        como alternativa.
      </p>
    </>
  );
}
