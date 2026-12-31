import { getCreditProfile } from '../api';
import { Icon, type IconName } from '../components/Icon';
import { TopBar } from '../components/TopBar';
import { Mascot } from '../components/Cloud';
import { formatBRL } from '../money';
import { useCreditResource } from '../components/CreditFlow';
import type { View } from '../App';
type Product = 'credit-card' | 'loan' | 'score';

export function CreditHub({ accountId,onBack,onOpen }: { accountId:string; onBack:()=>void; onOpen:(view:View)=>void }) {
  const {data:profile}=useCreditResource(()=>getCreditProfile(accountId));
  const products: {target:Product;label:string;subtitle:string;icon:IconName;value?:string}[] = [
    {target:'credit-card',label:'Cartão de crédito',subtitle:'Compras, limite e faturas',icon:'card'},
    {target:'loan',label:'Empréstimo',subtitle:'Simule e acompanhe parcelas',icon:'loan',
      value:profile?formatBRL(profile.maximumLoan12MonthsCents):undefined},
    {target:'score',label:'Nimbo Score',subtitle:'Conheça seu perfil de crédito',icon:'score',
      value:profile?String(profile.score)+' / 1000':undefined},
  ];
  return <main className="screen credit-screen credit-hub">
    <TopBar title="Crédito" onBack={onBack}/>
    <section className="credit-loan-hero">
      <div><h2>Seu crédito, do seu jeito</h2><small>Conheça as opções disponíveis e acompanhe sua vida financeira no Nimbo.</small></div>
      <Mascot mood="calm" size={82}/>
    </section>
    <section className="card menu-options" aria-label="Produtos de crédito">
      {products.map(product=><button className="menu-option" key={product.target} onClick={()=>onOpen(product.target)}>
        <span className="upcoming__icon"><Icon name={product.icon}/></span>
        <span className="menu-option__text"><strong>{product.label}</strong><small>{product.subtitle}</small>
          {product.value&&<small className="credit-hub-value">{product.target==='loan'?'Em até 12 meses: ':''}{product.value}</small>}
        </span>
        <Icon name="next" size={18}/>
      </button>)}
    </section>
    <p className="hint center">Crédito fictício para demonstração. Nenhum dinheiro real é movimentado.</p>
  </main>;
}
