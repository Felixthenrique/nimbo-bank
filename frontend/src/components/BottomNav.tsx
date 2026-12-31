import { Icon, type IconName } from './Icon';

export type MainTab = 'home' | 'pix' | 'credit' | 'statement' | 'menu';

const tabs: { target: MainTab; label: string; icon: IconName }[] = [
  { target: 'home', label: 'Início', icon: 'home' },
  { target: 'pix', label: 'Pix', icon: 'pix' },
  { target: 'credit', label: 'Crédito', icon: 'card' },
  { target: 'statement', label: 'Extrato', icon: 'statement' },
  { target: 'menu', label: 'Menu', icon: 'menu' },
];

export function BottomNav({ active, onNavigate }: { active: MainTab; onNavigate: (tab: MainTab) => void }) {
  return (
    <nav className="bottom-nav" aria-label="Navegação principal">
      {tabs.map(({ target, label, icon }) => (
        <button key={target} type="button" className={`bottom-nav__item ${active === target ? 'is-active' : ''}`}
          onClick={() => onNavigate(target)} aria-label={`Ir para ${label}`} aria-current={active === target ? 'page' : undefined}>
          <span className="bottom-nav__icon"><Icon name={icon} size={22} /></span>
          <span>{label}</span>
        </button>
      ))}
    </nav>
  );
}
