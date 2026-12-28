import { useEffect, useState } from 'react';
import { checkPendingPix, type Transaction } from '../api';
import { listPendingPix } from '../pendingPix';
import { asApiError } from '../useStatement';
import { formatDateTime } from '../format';
import { TransactionReceipt } from '../components/TransactionReceipt';
import { HiddenBalance } from '../components/Cloud';
import { Icon, type IconName } from '../components/Icon';
import { TopBar } from '../components/TopBar';
import { formatBRL } from '../money';
import { formatPixKey, keyTypeLabel } from '../pix';
import { balanceHidden, savedContacts, type PixContact } from '../storage';

export type PixShortcut = 'scan' | 'paste' | 'keys' | 'receive';

interface Props {
  accountId: string;
  balanceCents?: number;
  onBack: () => void;
  onOpen: (target: PixShortcut) => void;
  onPickContact: (contact: PixContact) => void;
  onNewTransfer: () => void;
  onSettled?: () => void;
}

// Cada rótulo quebra em duas linhas fixas; o nome acessível continua sendo a frase inteira.
const shortcuts: { target: PixShortcut; lines: [string, string]; icon: IconName }[] = [
  { target: 'scan', lines: ['Ler', 'QR Code'], icon: 'scan' },
  { target: 'paste', lines: ['Pix', 'Copia e Cola'], icon: 'paste' },
  { target: 'keys', lines: ['Minhas', 'chaves'], icon: 'key' },
  { target: 'receive', lines: ['Gerar', 'QR Code'], icon: 'qr' },
];

const SUGGESTIONS = 4;

/** Área Pix: atalhos, destinatários de exemplo e o início de uma nova transferência. */
export function PixHub({ accountId, balanceCents, onBack, onOpen, onPickContact, onNewTransfer, onSettled }: Props) {
  // Os mais recentes primeiro; a lista vem dos destinatários fictícios já criados por esta conta.
  const contacts = savedContacts(accountId).slice(-SUGGESTIONS).reverse();
  const [pending, setPending] = useState(() => listPendingPix(accountId));
  const [checking, setChecking] = useState<string | null>(null);
  const [feedback, setFeedback] = useState('');
  const [receipt, setReceipt] = useState<Transaction | null>(null);

  useEffect(() => {
    const reload = () => setPending(listPendingPix(accountId));
    reload();
    window.addEventListener('storage', reload);
    return () => window.removeEventListener('storage', reload);
  }, [accountId]);

  async function consult(id: string) {
    if (checking) return;
    setChecking(id);
    setFeedback('');
    try {
      const result = await checkPendingPix(accountId, id);
      if (result) {
        setReceipt(result);
        setPending(listPendingPix(accountId));
        onSettled?.();
      } else {
        setFeedback('O servidor ainda não confirmou este Pix. Isso não significa que ele falhou. Confira novamente antes de iniciar outro pagamento igual.');
      }
    } catch (e) {
      setFeedback(asApiError(e).message);
    } finally {
      setChecking(null);
    }
  }
  if (receipt) return <TransactionReceipt transaction={receipt} onBack={() => setReceipt(null)} />;

  return (
    <main className="screen pix-hub">
      <TopBar title="Pix" onBack={onBack} />
      {balanceCents !== undefined && (
        <p className="pix-hub__balance muted small">
          Saldo disponível: <strong>{balanceHidden() ? <HiddenBalance size={32} /> : formatBRL(balanceCents)}</strong>
        </p>
      )}

      <nav className="shortcuts" aria-label="Atalhos Pix">
        {shortcuts.map((s) => (
          <button key={s.target} className="action" onClick={() => onOpen(s.target)}>
            <span className="action__icon">
              <Icon name={s.icon} />
            </span>
            <span className="action__line">{s.lines[0]}</span> <span className="action__line">{s.lines[1]}</span>
          </button>
        ))}
      </nav>

      {pending.length > 0 && (
        <section className="card stack" aria-labelledby="pending-pix-title">
          <h2 id="pending-pix-title">Pix pendentes de confirmação</h2>
          <p className="hint">Consulte o resultado de uma tentativa anterior sem movimentar seu saldo.</p>
          {pending.map((p) => (
            <div key={p.id} className="pending-pix-row">
              <span className="small muted">{formatDateTime(p.createdAt)}</span>
              <button className="btn btn--secondary" disabled={checking !== null} onClick={() => void consult(p.id)}>
                {checking === p.id ? 'Consultando…' : 'Consultar situação'}
              </button>
            </div>
          ))}
          {feedback && <p className="alert alert--info" role="status">{feedback}</p>}
        </section>
      )}

      <section className="card" aria-labelledby="suggestions-title">
        <div className="section-head">
          <h2 id="suggestions-title">Enviar para</h2>
        </div>
        {contacts.length === 0 ? (
          <p className="hint">
            Ainda não há destinatários de exemplo. Em Nova transferência, crie um destinatário fictício.
          </p>
        ) : (
          <ul className="contact-list">
            {contacts.map((c) => (
              <li key={c.key}>
                <button className="contact" onClick={() => onPickContact(c)}>
                  <span className="recipient__avatar">{c.name.charAt(0)}</span>
                  <span className="recipient__main">
                    <span>{c.name}</span>
                    <span className="small muted">
                      {keyTypeLabel[c.keyType]} · {formatPixKey(c.keyType, c.key)}
                    </span>
                  </span>
                  <Icon name="next" size={18} />
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <div className="pix-hub__foot">
        <button className="btn btn--primary" onClick={onNewTransfer}>
          <Icon name="send" size={20} />
          Nova transferência
        </button>
        <p className="hint center">Simulação: nomes e chaves são fictícios e nada é enviado a bancos reais.</p>
      </div>
    </main>
  );
}
