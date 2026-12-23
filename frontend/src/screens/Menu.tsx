import { Icon, type IconName } from '../components/Icon';
import { TopBar } from '../components/TopBar';
import type { View } from '../App';

type Destination = 'keys' | 'receive' | 'deposit';
const items: { target: Destination; label: string; description: string; icon: IconName }[] = [
  { target: 'keys', label: 'Minhas chaves', description: 'Cadastre e gerencie suas chaves Pix.', icon: 'key' },
  { target: 'receive', label: 'Receber com QR Code', description: 'Gere um código Pix de teste.', icon: 'qr' },
  { target: 'deposit', label: 'Crédito de teste', description: 'Adicione saldo fictício à conta.', icon: 'deposit' },
];

export function Menu({ onBack, onOpen }: { onBack: () => void; onOpen: (view: View) => void }) {
  return (
    <main className="screen menu-screen">
      <TopBar title="Menu" onBack={onBack} />
      <section className="card menu-options" aria-label="Serviços da conta">
        <h2>Minha conta</h2>
        {items.map(item => (
          <button key={item.target} className="menu-option" onClick={() => onOpen(item.target)}>
            <span className="upcoming__icon"><Icon name={item.icon} size={22} /></span>
            <span className="menu-option__text"><strong>{item.label}</strong><small>{item.description}</small></span>
            <Icon name="next" size={18} />
          </button>
        ))}
      </section>
      <button className="btn btn--secondary" onClick={() => onOpen('profile')}>Meu perfil</button>
    </main>
  );
}
