import { useState } from "react";
import type { Transaction } from "../api";
import { formatDateTime, isCredit, shortId, transactionLabel } from "../format";
import { formatBRL } from "../money";
import { formatPixKey, keyTypeLabel } from "../pix";
import { Mascot } from "./Cloud";
import { Icon } from "./Icon";
import { TopBar } from "./TopBar";

interface Props {
  transaction: Transaction;
  onBack: () => void;
}

/** O comprovante usa exclusivamente os dados do lançamento já confirmado pelo servidor. */
export function TransactionReceipt({ transaction: tx, onBack }: Props) {
  const [feedback, setFeedback] = useState("");
  const title = transactionLabel(tx);
  const party =
    tx.counterpartyName ??
    (tx.counterpartyAccountId ? shortId(tx.counterpartyAccountId) : null);
  const rows = [
    { label: "Operação", value: title },
    ...(party ? [{ label: isCredit(tx) ? "De" : "Para", value: party }] : []),
    ...(tx.pixKey && tx.pixKeyType
      ? [
          {
            label: keyTypeLabel[tx.pixKeyType],
            value: formatPixKey(tx.pixKeyType, tx.pixKey),
          },
        ]
      : []),
    ...(tx.description ? [{ label: "Descrição", value: tx.description }] : []),
    { label: "Data e hora", value: formatDateTime(tx.timestamp) },
    { label: "Identificador", value: tx.transactionId },
  ];

  const receiptText = [
    "Nimbo | Comprovante simulado",
    `Valor: ${formatBRL(tx.amountCents)}`,
    ...rows.map(({ label, value }) => `${label}: ${value}`),
  ].join("\n");

  async function copy() {
    try {
      await navigator.clipboard.writeText(receiptText);
      setFeedback("Comprovante copiado.");
    } catch {
      setFeedback(
        "Não foi possível copiar. Os dados continuam disponíveis nesta tela.",
      );
    }
  }

  async function share() {
    if (typeof navigator.share !== "function") {
      await copy();
      return;
    }
    try {
      await navigator.share({
        title: "Nimbo | Comprovante simulado",
        text: receiptText,
      });
    } catch (error) {
      if (!(error instanceof DOMException && error.name === "AbortError"))
        setFeedback(
          "Não foi possível compartilhar. Você pode copiar os dados.",
        );
    }
  }

  return (
    <main className="screen receipt-screen">
      <TopBar title="Comprovante" onBack={onBack} />
      <div className="receipt-hero">
        <span className="success-pill">
          <Icon name="check" size={16} /> Concluído
        </span>
        <Mascot mood="happy" size={128} />
        <h2>{title}</h2>
        <strong className="receipt-amount">{formatBRL(tx.amountCents)}</strong>
      </div>
      <section className="card receipt-card">
        <dl className="details">
          {rows
            .filter((row) => row.label !== "Identificador")
            .map(({ label, value }) => (
              <div key={label}>
                <dt>{label}</dt>
                <dd>{value}</dd>
              </div>
            ))}
        </dl>
        <details className="technical-details">
          <summary>Ver detalhes</summary>
          <p className="hint">Identificador da operação</p>
          <p className="mono">{tx.transactionId}</p>
        </details>
      </section>
      <button className="btn btn--primary" onClick={() => void share()}>
        <Icon name="share" size={18} /> Compartilhar comprovante
      </button>
      <button className="btn btn--secondary" onClick={() => void copy()}>
        <Icon name="copy" size={18} /> Copiar comprovante
      </button>
      {feedback && (
        <p role="status" className="hint center">
          {feedback}
        </p>
      )}
      <p className="hint center">Comprovante simulado · Nimbo</p>
    </main>
  );
}
