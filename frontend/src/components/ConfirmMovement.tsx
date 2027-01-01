import {
  useEffect,
  useRef,
  useState,
  type FormEvent,
  type ReactNode,
} from "react";
import {
  authorizeWithDevice,
  authorizeWithPin,
  deviceAuthenticationOptions,
  getSecurity,
  type MovementOperation,
  type SecurityStatus,
} from "../api";
import { asApiError } from "../useStatement";
import { deviceSupport, getDeviceAssertion } from "../webauthn";
import { Icon } from "./Icon";
import { PinInput } from "./PinInput";
import { PinSetup } from "./PinSetup";

interface Props {
  accountId: string;
  operation: MovementOperation;
  // Resumo da operação, já revisado, exibido de novo acima do PIN.
  summary: ReactNode;
  actionLabel: string;
  // Recebe o token de uso único. Quem chama envia a operação uma única vez.
  onAuthorized: (token: string) => void;
}

type Load = { status: SecurityStatus } | { error: string } | null;

/**
 * Confirmação de uma saída de dinheiro: PIN fictício de 6 dígitos ou, se o aparelho permitir e já
 * estiver cadastrado, a biometria/bloqueio de tela via WebAuthn. Nada é enviado sem um toque explícito.
 * Erros ficam nesta tela: PIN incorreto limpa o campo, biometria cancelada volta para o PIN.
 */
export function ConfirmMovement({
  accountId,
  operation,
  summary,
  actionLabel,
  onAuthorized,
}: Props) {
  const [load, setLoad] = useState<Load>(null);
  const [pin, setPin] = useState("");
  const [pinError, setPinError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busy, setBusy] = useState<"pin" | "device" | null>(null);
  const [deviceReady, setDeviceReady] = useState(false);
  const inFlight = useRef(false);
  const active = useRef(true);
  const abortDevice = useRef<AbortController | null>(null);

  async function loadStatus() {
    setLoad(null);
    try {
      const status = await getSecurity(accountId);
      setLoad({ status });
      const device = status.device;
      if (device.enabled && device.credentials.length > 0) {
        setDeviceReady((await deviceSupport(device.rpId)).ok);
      }
    } catch (e) {
      setLoad({ error: asApiError(e).message });
    }
  }

  useEffect(() => {
    active.current = true;
    void loadStatus();
    return () => {
      // Voltar da confirmação cancela o aparelho e descarta qualquer resposta atrasada.
      active.current = false;
      abortDevice.current?.abort();
    };
  }, [accountId]);

  async function confirmWithPin(event: FormEvent) {
    event.preventDefault();
    if (inFlight.current) return;
    if (pin.length !== 6) {
      setPinError("Digite os 6 dígitos do PIN.");
      return;
    }
    inFlight.current = true;
    setBusy("pin");
    setPinError(null);
    setNotice(null);
    try {
      const { token } = await authorizeWithPin(accountId, pin, operation);
      if (!active.current) return;
      setPin("");
      onAuthorized(token);
    } catch (e) {
      const error = asApiError(e);
      setPin("");
      if (error.kind === "pin_not_configured") {
        await loadStatus();
      }
      setPinError(error.message);
    } finally {
      inFlight.current = false;
      setBusy(null);
    }
  }

  async function confirmWithDevice() {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy("device");
    const controller = new AbortController();
    abortDevice.current = controller;
    setPinError(null);
    setNotice(null);
    try {
      const options = await deviceAuthenticationOptions(accountId, operation);
      if (!active.current || controller.signal.aborted) return;
      const result = await getDeviceAssertion(
        options.publicKey,
        controller.signal,
      );
      if (!active.current || controller.signal.aborted) return;
      if (!result.ok) {
        // Cancelar ou falhar no aparelho nunca envia nada; o PIN continua disponível.
        setNotice(
          result.cancelled
            ? "Biometria cancelada. Nada foi enviado. Confirme com o PIN."
            : "O aparelho não conseguiu confirmar. Nada foi enviado. Confirme com o PIN.",
        );
        return;
      }
      const { token } = await authorizeWithDevice(
        accountId,
        options.requestId,
        result.credential,
      );
      if (active.current && !controller.signal.aborted) onAuthorized(token);
    } catch (e) {
      if (active.current)
        setNotice(`Nada foi enviado. ${asApiError(e).message}`);
    } finally {
      abortDevice.current = null;
      inFlight.current = false;
      if (active.current) setBusy(null);
    }
  }

  if (load === null) {
    return (
      <div className="empty" role="status">
        <span className="spinner" aria-hidden="true" />
        <p>Carregando a confirmação…</p>
      </div>
    );
  }

  if ("error" in load) {
    return (
      <section className="stack">
        <p className="alert alert--error" role="alert">
          {load.error}
        </p>
        <button
          className="btn btn--secondary"
          onClick={() => void loadStatus()}
        >
          Tentar de novo
        </button>
      </section>
    );
  }

  const { status } = load;

  if (!status.pinConfigured) {
    return (
      <section className="stack">
        {summary}
        <div className="card stack">
          <h2 className="card__title">Cadastre seu PIN de movimentação</h2>
          <p className="muted">
            6 dígitos para confirmar movimentações. Depois do cadastro, confirme{" "}
            {operation.type === "PIX" ? "este Pix" : "esta operação"}.
          </p>
          <PinSetup
            accountId={accountId}
            onDone={(next) => {
              setLoad({ status: next });
              setNotice(
                "PIN cadastrado. Digite o PIN para confirmar esta operação.",
              );
            }}
          />
        </div>
      </section>
    );
  }

  return (
    <section className="stack">
      {summary}
      {notice && (
        <p className="alert alert--info" role="status">
          {notice}
        </p>
      )}
      {status.pinLocked && !pinError && (
        <p className="alert alert--error" role="alert">
          Muitas tentativas erradas. A confirmação por PIN está bloqueada por
          alguns minutos.
        </p>
      )}
      <form className="stack" onSubmit={confirmWithPin} noValidate>
        <PinInput
          label="PIN de movimentação"
          value={pin}
          onChange={(value) => {
            setPin(value);
            setPinError(null);
          }}
          error={pinError}
          disabled={busy !== null}
          autoFocus
        />
        <button
          className="btn btn--primary"
          type="submit"
          disabled={busy !== null}
          aria-busy={busy === "pin"}
        >
          {busy === "pin" ? (
            <span className="spinner" aria-hidden="true" />
          ) : null}
          {busy === "pin" ? "Conferindo…" : actionLabel}
        </button>
      </form>
      {deviceReady && (
        <div className="stack device-option">
          <button
            type="button"
            className="btn btn--secondary"
            onClick={confirmWithDevice}
            disabled={busy !== null}
            aria-busy={busy === "device"}
          >
            <Icon name="shield" size={18} />
            {busy === "device"
              ? "Aguardando o aparelho…"
              : "Usar biometria do aparelho"}
          </button>
          <p className="hint center">
            O sistema pode pedir Face ID, digital ou o PIN/senha do próprio
            aparelho. A biometria não sai do aparelho.
          </p>
        </div>
      )}
    </section>
  );
}
