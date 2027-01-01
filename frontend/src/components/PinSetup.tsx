import { useRef, useState, type FormEvent } from "react";
import { createPin, type SecurityStatus } from "../api";
import { asApiError } from "../useStatement";
import { PinInput, pinProblem } from "./PinInput";

/** Cadastro inicial do PIN de movimentação (uma vez por conta). O PIN não fica guardado no app. */
export function PinSetup({
  accountId,
  onDone,
}: {
  accountId: string;
  onDone: (status: SecurityStatus) => void;
}) {
  const [pin, setPin] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (inFlight.current) return;
    const problem =
      pinProblem(pin) ??
      (pin !== confirmation ? "Os dois PINs digitados não são iguais." : null);
    if (problem) {
      setError(problem);
      return;
    }
    inFlight.current = true;
    setBusy(true);
    setError(null);
    try {
      const status = await createPin(accountId, pin, confirmation);
      setPin("");
      setConfirmation("");
      onDone(status);
    } catch (e) {
      setError(asApiError(e).message);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <form className="stack" onSubmit={submit} noValidate>
      <p className="hint">Evite sequências e números repetidos.</p>
      <PinInput
        label="Novo PIN de movimentação"
        value={pin}
        onChange={setPin}
        disabled={busy}
      />
      <PinInput
        label="Repita o PIN"
        value={confirmation}
        onChange={setConfirmation}
        error={error}
        disabled={busy}
      />
      <button
        className="btn btn--primary"
        type="submit"
        disabled={busy}
        aria-busy={busy}
      >
        {busy ? "Cadastrando…" : "Cadastrar PIN"}
      </button>
      <p className="hint">
        Não use a senha do seu banco ou celular. Para trocar o PIN, informe o
        atual.
      </p>
    </form>
  );
}
