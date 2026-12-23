import { useState, type FormEvent } from 'react';
import { Icon } from '../components/Icon';
import { TopBar } from '../components/TopBar';
import { MAX_CODE_LENGTH, parsePixCode, type PixCode } from '../pixCode';

interface Props {
  onBack: () => void;
  onCode: (code: PixCode) => void;
}

/** Pix Copia e Cola: recebe o mesmo texto do QR Code do Nimbo. */
export function PixPaste({ onBack, onCode }: Props) {
  const [text, setText] = useState('');
  const [error, setError] = useState<string | null>(null);
  const canRead = typeof navigator !== 'undefined' && !!navigator.clipboard?.readText;

  function submit(event: FormEvent) {
    event.preventDefault();
    const parsed = parsePixCode(text);
    if (parsed.ok) onCode(parsed.code);
    else setError(parsed.message);
  }

  async function pasteFromClipboard() {
    try {
      setText((await navigator.clipboard.readText()).slice(0, MAX_CODE_LENGTH + 1));
      setError(null);
    } catch {
      setError('Sem acesso à área de transferência. Cole o código no campo.');
    }
  }

  return (
    <main className="screen">
      <TopBar title="Pix Copia e Cola" onBack={onBack} />

      <form className="stack" onSubmit={submit} noValidate>
        <div className="field">
          <div className="field__row">
            <label className="field__label" htmlFor="pix-code">
              Código Pix
            </label>
            {canRead && (
              <button type="button" className="btn btn--text btn--compact" onClick={pasteFromClipboard}>
                <Icon name="paste" size={18} />
                Colar
              </button>
            )}
          </div>
          <textarea
            id="pix-code"
            className={`input textarea mono ${error ? 'is-invalid' : ''}`}
            value={text}
            onChange={(e) => {
              setText(e.target.value);
              setError(null);
            }}
            maxLength={MAX_CODE_LENGTH + 1}
            rows={3}
            placeholder="Cole o código aqui"
            autoComplete="off"
            autoCapitalize="none"
            spellCheck={false}
            aria-invalid={!!error}
            aria-describedby={error ? 'code-error' : undefined}
          />
          {error && (
            <span id="code-error" className="field__error" role="alert">
              {error}
            </span>
          )}
        </div>
        <button className="btn btn--primary" type="submit">
          Continuar
        </button>
        <p className="hint">Você confere o destinatário e o valor antes de confirmar.</p>
      </form>
    </main>
  );
}
