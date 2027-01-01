import { useEffect, useState } from "react";
import { checkPendingPix, type Transaction } from "../api";
import { listPendingPix } from "../pendingPix";
import { asApiError } from "../useStatement";
import { formatDateTime } from "../format";
import { TransactionReceipt } from "../components/TransactionReceipt";
import { Icon, type IconName } from "../components/Icon";
import { TabHeading } from "../components/TabHeading";
import { Mascot } from "../components/Cloud";
import { TopBar } from "../components/TopBar";
import { BrandBar } from "../components/BrandBar";
import { formatPixKey, keyTypeLabel } from "../pix";
import { savedContacts, type PixContact } from "../storage";

export type PixShortcut = "scan" | "paste" | "keys" | "receive";

interface Props {
  accountId: string;
  onBack: () => void;
  onOpen: (target: PixShortcut) => void;
  onPickContact: (contact: PixContact) => void;
  onNewTransfer: () => void;
  onSettled?: () => void;
  onProfile?: () => void;
}

// Cada rótulo quebra em duas linhas fixas; o nome acessível continua sendo a frase inteira.
const shortcuts: {
  target: PixShortcut;
  lines: [string, string];
  icon: IconName;
}[] = [
  { target: "scan", lines: ["Ler", "QR Code"], icon: "scan" },
  { target: "paste", lines: ["Pix", "Copia e Cola"], icon: "paste" },
  { target: "receive", lines: ["Gerar", "QR Code"], icon: "qr" },
  { target: "keys", lines: ["Minhas", "chaves"], icon: "key" },
];

const SUGGESTIONS = 4;

/** Área Pix: atalhos, destinatários de exemplo e o início de uma nova transferência. */
export function PixHub({
  accountId,
  onBack,
  onOpen,
  onPickContact,
  onNewTransfer,
  onSettled,
  onProfile,
}: Props) {
  // Os mais recentes primeiro; a lista vem dos destinatários fictícios já criados por esta conta.
  const contacts = savedContacts(accountId).slice(-SUGGESTIONS).reverse();
  const [pending, setPending] = useState(() => listPendingPix(accountId));
  const [checking, setChecking] = useState<string | null>(null);
  const [feedback, setFeedback] = useState("");
  const [receipt, setReceipt] = useState<Transaction | null>(null);

  useEffect(() => {
    const reload = () => setPending(listPendingPix(accountId));
    reload();
    window.addEventListener("storage", reload);
    return () => window.removeEventListener("storage", reload);
  }, [accountId]);

  async function consult(id: string) {
    if (checking) return;
    setChecking(id);
    setFeedback("");
    try {
      const result = await checkPendingPix(accountId, id);
      if (result) {
        setReceipt(result);
        setPending(listPendingPix(accountId));
        onSettled?.();
      } else {
        setFeedback(
          "O servidor ainda não confirmou este Pix. Isso não significa que ele falhou. Confira novamente antes de iniciar outro pagamento igual.",
        );
      }
    } catch (e) {
      setFeedback(asApiError(e).message);
    } finally {
      setChecking(null);
    }
  }
  if (receipt)
    return (
      <TransactionReceipt
        transaction={receipt}
        onBack={() => setReceipt(null)}
      />
    );

  return (
    <main className="screen pix-hub">
      {onProfile && <BrandBar accountId={accountId} onProfile={onProfile} />}
      {onProfile ? (
        <TabHeading title="Pix" />
      ) : (
        <TopBar title="Pix" onBack={onBack} />
      )}

      <button className="btn btn--primary" onClick={onNewTransfer}>
        <Icon name="pix" size={22} /> Nova transferência
      </button>
      <nav className="pix-shortcuts" aria-label="Atalhos Pix">
        {["Enviar", "Receber"].map((group, index) => (
          <section className="stack" key={group}>
            <h2>{group}</h2>
            <div className="pix-shortcut-grid">
              {shortcuts.slice(index * 2, index * 2 + 2).map((s) => (
                <button
                  key={s.target}
                  className="pix-tile"
                  onClick={() => onOpen(s.target)}
                >
                  <Icon name={s.icon} size={26} />
                  <span>{s.lines.join(" ")}</span>
                </button>
              ))}
            </div>
          </section>
        ))}
      </nav>

      {pending.length > 0 && (
        <section className="card stack" aria-labelledby="pending-pix-title">
          <h2 id="pending-pix-title">Pix pendentes de confirmação</h2>
          <p className="hint">
            Consulte o resultado de uma tentativa anterior sem movimentar seu
            saldo.
          </p>
          {pending.map((p) => (
            <div key={p.id} className="pending-pix-row">
              <span className="small muted">{formatDateTime(p.createdAt)}</span>
              <button
                className="btn btn--secondary"
                disabled={checking !== null}
                onClick={() => void consult(p.id)}
              >
                {checking === p.id ? "Consultando…" : "Consultar situação"}
              </button>
            </div>
          ))}
          {feedback && (
            <p className="alert alert--info" role="status">
              {feedback}
            </p>
          )}
        </section>
      )}

      <section className="card" aria-labelledby="suggestions-title">
        <div className="section-head">
          <h2 id="suggestions-title">Enviar novamente</h2>
        </div>
        {contacts.length === 0 ? (
          <div className="empty empty--inline">
            <Mascot mood="calm" size={54} />
            <p className="hint">
              Nenhum destinatário recente. Crie um em Nova transferência.
            </p>
          </div>
        ) : (
          <ul className="contact-list">
            {contacts.map((c) => (
              <li key={c.key}>
                <button className="contact" onClick={() => onPickContact(c)}>
                  <span className="recipient__avatar">{c.name.charAt(0)}</span>
                  <span className="recipient__main">
                    <span>{c.name}</span>
                    <span className="small muted">
                      {keyTypeLabel[c.keyType]} ·{" "}
                      {formatPixKey(c.keyType, c.key)}
                    </span>
                  </span>
                  <Icon name="next" size={18} />
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>
    </main>
  );
}
