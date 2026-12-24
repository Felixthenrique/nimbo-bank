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
export function PixHub({ accountId, balanceCents, onBack, onOpen, onPickContact, onNewTransfer }: Props) {
  // Os mais recentes primeiro; a lista vem dos destinatários fictícios já criados por esta conta.
  const contacts = savedContacts(accountId).slice(-SUGGESTIONS).reverse();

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
