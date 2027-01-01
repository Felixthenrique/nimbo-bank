import { MoneyInput } from "../components/MoneyInput";
import { useRef, useState, type FormEvent } from "react";
import { createRandomPixKey, listPixKeys, type PixKey } from "../api";
import { Icon } from "../components/Icon";
import { TopBar } from "../components/TopBar";
import { checkAmount, formatAmount, formatBRL, parseBRL } from "../money";
import { encodePixCode } from "../pixCode";
import { formatPixKey, keyTypeLabel } from "../pix";
import { qrDataUrl } from "../qrImage";
import { asApiError } from "../useStatement";

/**
 * Chave usada para receber na própria conta: a aleatória, se houver, senão a primeira cadastrada.
 * Sem nenhuma chave, cria uma aleatória fictícia no servidor. A lista é sempre consultada antes,
 * então uma chave criada numa tentativa anterior é reaproveitada em vez de duplicada.
 */
export async function receiveKey(accountId: string): Promise<PixKey> {
  const keys = await listPixKeys(accountId);
  return (
    keys.find((k) => k.type === "RANDOM") ??
    keys[0] ??
    (await createRandomPixKey(accountId))
  );
}

interface Props {
  accountId: string;
  onBack: () => void;
  // Injetável nos testes; no app usa o gerador local da biblioteca qrcode.
  makeImage?: (text: string) => Promise<string>;
}

interface Generated {
  text: string;
  image: string | null;
  key: PixKey;
  amountCents: number | null;
}

const canDownload =
  typeof document !== "undefined" && "download" in document.createElement("a");

/** Gera um QR Code do Nimbo para receber na conta de teste desta sessão. */
export function PixReceive({
  accountId,
  onBack,
  makeImage = qrDataUrl,
}: Props) {
  const [amountText, setAmountText] = useState("");
  const [free, setFree] = useState(false);
  const [amountError, setAmountError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [generating, setGenerating] = useState(false);
  const [generated, setGenerated] = useState<Generated | null>(null);
  const [copied, setCopied] = useState(false);
  const [copyError, setCopyError] = useState(false);
  const inFlight = useRef(false);
  // Muda a cada edição; um resultado pedido antes da edição é descartado.
  const version = useRef(0);

  function edit(update: () => void) {
    version.current++;
    update();
    setGenerated(null);
    setAmountError(null);
    setCopied(false);
    setCopyError(false);
  }

  async function generate(event: FormEvent) {
    event.preventDefault();
    if (inFlight.current) return;
    let amountCents: number | null = null;
    if (!free) {
      amountCents = parseBRL(amountText);
      const problem = checkAmount(amountCents);
      if (problem) {
        setAmountError(problem);
        return;
      }
      setAmountText(formatAmount(amountCents!));
    }
    const asked = version.current;
    inFlight.current = true;
    setGenerating(true);
    setError(null);
    try {
      const key = await receiveKey(accountId);
      const text = encodePixCode({
        keyType: key.type,
        key: key.value,
        keyId: key.keyId,
        amountCents,
      });
      // Sem imagem (por exemplo, canvas bloqueado), o código em texto continua disponível.
      const image = await makeImage(text).catch(() => null);
      if (asked === version.current)
        setGenerated({ text, image, key, amountCents });
    } catch (e) {
      if (asked === version.current)
        setError(`Não foi possível gerar o QR Code. ${asApiError(e).message}`);
    } finally {
      inFlight.current = false;
      setGenerating(false);
    }
  }

  async function copy() {
    if (!generated) return;
    try {
      await navigator.clipboard.writeText(generated.text);
      setCopyError(false);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopyError(true);
    }
  }

  return (
    <main className="screen">
      <TopBar title="Gerar QR Code" onBack={onBack} />

      <form
        className="stack"
        onSubmit={generate}
        noValidate
        hidden={!!generated}
      >
        <p className="hint">
          Defina um valor ou deixe quem paga escolher. Se necessário, criaremos
          uma chave aleatória.
        </p>
        <div className="field">
          <label className="field__label" htmlFor="receive-amount">
            Valor
          </label>
          <span
            className={`money-input ${amountError ? "is-invalid" : ""} ${free ? "is-disabled" : ""}`}
          >
            <span className="money-input__prefix">R$</span>
            <MoneyInput
              id="receive-amount"
              value={free ? "" : amountText}
              onValueChange={(value) => edit(() => setAmountText(value))}
              disabled={free}
              placeholder="0,00"
              autoComplete="off"
              aria-invalid={!!amountError}
              aria-describedby={
                amountError ? "receive-amount-error" : undefined
              }
            />
          </span>
          {amountError && (
            <span
              id="receive-amount-error"
              className="field__error"
              role="alert"
            >
              {amountError}
            </span>
          )}
        </div>
        <label className="toggle">
          <input
            type="checkbox"
            checked={free}
            onChange={(e) => edit(() => setFree(e.target.checked))}
          />
          <span>Quem paga escolhe o valor</span>
        </label>
        {error && (
          <p className="alert alert--error" role="alert">
            {error}
          </p>
        )}
        <button
          className="btn btn--primary"
          type="submit"
          disabled={generating}
          aria-busy={generating}
        >
          <Icon name="qr" size={20} />
          {generating ? "Gerando…" : "Gerar QR Code"}
        </button>
      </form>

      {generated && (
        <section className="card qr-result" aria-label="QR Code gerado">
          <h2>QR Code gerado</h2>
          <strong className="receipt-amount">
            {generated.amountCents === null
              ? "Valor livre"
              : formatBRL(generated.amountCents)}
          </strong>
          {generated.amountCents === null && (
            <p className="hint">Quem paga escolhe o valor</p>
          )}
          {generated.image ? (
            <img
              className="qr-result__image"
              src={generated.image}
              alt="QR Code Pix do Nimbo"
              width={240}
              height={240}
            />
          ) : (
            <p className="hint">
              Não foi possível desenhar a imagem. Use o código em texto abaixo.
            </p>
          )}
          <div className="qr-result__actions">
            <button className="btn btn--primary" onClick={copy}>
              <Icon name={copied ? "check" : "copy"} size={20} />
              {copied ? "Código copiado" : "Copiar código"}
            </button>
            {generated.image && canDownload && (
              <a
                className="btn btn--secondary"
                href={generated.image}
                download="nimbo-pix-qr.png"
              >
                <Icon name="download" size={20} />
                Baixar imagem
              </a>
            )}
          </div>
          <button className="btn btn--text" onClick={() => edit(() => {})}>
            Editar valor
          </button>
          {copyError && (
            <p role="status" className="hint">
              Não foi possível copiar automaticamente. Abra os detalhes e copie
              o código.
            </p>
          )}
          <details className="technical-details" open={copyError || undefined}>
            <summary>Ver detalhes</summary>
            <dl className="details">
              <div>
                <dt>{keyTypeLabel[generated.key.type]}</dt>
                <dd className="mono">
                  {formatPixKey(generated.key.type, generated.key.value)}
                </dd>
              </div>
            </dl>
            {generated.image && (
              <code className="code-box" aria-label="Código Pix Copia e Cola">
                {generated.text}
              </code>
            )}
          </details>
          {!generated.image && (
            <code className="code-box" aria-label="Código Pix Copia e Cola">
              {generated.text}
            </code>
          )}

          <p className="hint">
            Funciona apenas no Nimbo. O código deixa de valer se a chave for
            removida.
          </p>
        </section>
      )}
    </main>
  );
}
