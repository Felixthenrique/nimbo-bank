import { useState, type FormEvent } from "react";
import { Icon } from "../components/Icon";
import { TopBar } from "../components/TopBar";
import { Mascot } from "../components/Cloud";
import { MAX_CODE_LENGTH, parsePixCode, type PixCode } from "../pixCode";

interface Props {
  onBack: () => void;
  onCode: (code: PixCode) => void;
}

/** Copy-and-paste entry point for the same simulated payload used by Nimbo QR codes. */
export function PixPaste({ onBack, onCode }: Props) {
  const [text, setText] = useState("");
  const [error, setError] = useState<string | null>(null);
  const canRead =
    typeof navigator !== "undefined" && !!navigator.clipboard?.readText;

  function submit(event: FormEvent) {
    event.preventDefault();
    const parsed = parsePixCode(text);
    if (parsed.ok) onCode(parsed.code);
    else setError(parsed.message);
  }

  async function pasteFromClipboard() {
    try {
      setText(
        (await navigator.clipboard.readText()).slice(0, MAX_CODE_LENGTH + 1),
      );
      setError(null);
    } catch {
      setError("Sem acesso à área de transferência. Cole o código no campo.");
    }
  }

  return (
    <main className="screen pix-paste">
      <TopBar title="Pix Copia e Cola" onBack={onBack} />

      <section className="pix-paste-intro">
        <div className="pix-paste-illustration">
          <Mascot mood="calm" size={108} />
          <span aria-hidden="true">
            <Icon name="paste" size={27} />
          </span>
        </div>
        <h2>Já tem um código Pix?</h2>
        <p className="muted">
          Cole o código recebido para encontrar o destinatário e conferir os
          dados do pagamento.
        </p>
      </section>

      <form className="card stack pix-paste-card" onSubmit={submit} noValidate>
        <div className="field">
          <div className="field__row">
            <label className="field__label" htmlFor="pix-code">
              Código Pix
            </label>
            <span className="hint small">
              {text.trim() ? "Código preenchido" : "Obrigatório"}
            </span>
          </div>
          <textarea
            id="pix-code"
            className={`input textarea pix-paste-input ${error ? "is-invalid" : ""}`}
            value={text}
            onChange={(e) => {
              setText(e.target.value);
              setError(null);
            }}
            maxLength={MAX_CODE_LENGTH + 1}
            rows={4}
            placeholder="Cole o código aqui"
            autoComplete="off"
            autoCapitalize="none"
            spellCheck={false}
            aria-invalid={!!error}
            aria-describedby={error ? "code-error" : undefined}
          />
          {canRead && (
            <button
              type="button"
              className="btn btn--secondary pix-paste-clipboard"
              onClick={pasteFromClipboard}
            >
              <Icon name="paste" size={18} /> Colar código
            </button>
          )}
          {error && (
            <span id="code-error" className="field__error" role="alert">
              {error}
            </span>
          )}
        </div>
        <button className="btn btn--primary" type="submit">
          Continuar <Icon name="next" size={18} />
        </button>
      </form>
      <section className="pix-paste-next">
        <span className="upcoming__icon">
          <Icon name="shield" size={22} />
        </span>
        <div>
          <strong>Você está no controle</strong>
          <p>
            Você confere o destinatário e o valor antes de confirmar. Nada será
            enviado nesta etapa.
          </p>
        </div>
      </section>
    </main>
  );
}
