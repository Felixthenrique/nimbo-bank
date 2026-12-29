import { useId, type ReactNode, type SVGProps } from 'react';

// A nuvem é a união de três círculos e um retângulo; o mesmo desenho serve ao logo e ao mascote.
function CloudShape(props: SVGProps<SVGGElement>) {
  return (
    <g {...props}>
      <circle cx="19" cy="30" r="10" />
      <circle cx="45" cy="30" r="10" />
      <circle cx="31" cy="22" r="13" />
      <rect x="19" y="26" width="26" height="14" />
    </g>
  );
}

export function Logo({ size = 32 }: { size?: number }) {
  return (
    <svg className="logo" width={size} height={size * 0.72} viewBox="7 7 50 35" aria-hidden="true">
      <CloudShape fill="currentColor" />
    </svg>
  );
}

/** Nuvem decorativa e discreta, usada no fundo do cartão de saldo. */
export function CloudMark({ className }: { className?: string }) {
  return (
    <svg className={className} viewBox="7 7 50 35" aria-hidden="true" focusable="false">
      <CloudShape fill="currentColor" />
    </svg>
  );
}

// A nuvem de olhos fechados guarda o saldo até o usuário decidir mostrá-lo.
export function HiddenBalance({ size = 60 }: { size?: number }) {
  const id = useId();
  return (
    <span role="img" aria-label="Saldo oculto" style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
      <span aria-hidden="true">R$</span>
      <svg width={size} height={size * 0.72} viewBox="0 0 72 49" aria-hidden="true">
        <MascotBody id={id} />
        <g className="mascot__face" fill="none" strokeWidth="2.1" strokeLinecap="round">
          <path d="M23 29q3 4 6 0M36 29q3 4 6 0M29 35q3.5 3 7 0" />
        </g>
      </svg>
    </span>
  );
}

export type Mood = 'calm' | 'happy' | 'sad' | 'busy';

const faces: Record<Mood, ReactNode> = {
  calm: (
    <>
      <circle cx="26" cy="29" r="1.7" />
      <circle cx="39" cy="29" r="1.7" />
      <path d="M29.5 35h6" />
    </>
  ),
  happy: (
    <>
      <path d="M22 29q3.5-5 7 0M36 29q3.5-5 7 0" />
      <path d="M28.5 35q4 5 8 0" />
    </>
  ),
  sad: (
    <>
      <path d="M22 26l6-2M37 24l6 2" />
      <circle cx="26" cy="30" r="1.7" />
      <circle cx="39" cy="30" r="1.7" />
      <path d="M28.5 38q4-5 8 0" />
    </>
  ),

  busy: (
    <>
      <circle cx="26" cy="29" r="1.7" />
      <circle cx="39" cy="29" r="1.7" />
      <path d="M29.5 35h6" />
    </>
  ),
};

/** O corpo tem contorno contínuo, para que o degradê não marque a união das formas. */
function MascotBody({ id }: { id: string }) {
  return <>
    <defs><linearGradient id={id} x1="0" y1="0" x2="0.7" y2="1">
      <stop className="mascot__gradient-start" offset="0%" />
      <stop className="mascot__gradient-end" offset="100%" />
    </linearGradient></defs>
    <path className="mascot__body" fill={`url(#${id})`}
      d="M16 43C7 43 2 37 2 29c0-8 6-14 14-15C19 5 27 1 35 2c10 1 16 7 19 15 8 0 14 6 14 13 0 8-6 13-15 13Z" />
  </>;
}

/** Mascote: estados neutro, feliz, triste e ocupado, com marcas de expressão. */
export function Mascot({ mood, size = 96 }: { mood: Mood; size?: number }) {
  const id = useId();
  return (
    <div className={`mascot mascot--${mood}`} style={{ width: size }} aria-hidden="true">
      <svg viewBox="-2 -10 82 60" width={size}>
        <MascotBody id={id} />
        <g className="mascot__face" fill="none" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round">
          {faces[mood]}
        </g>
        {mood === 'happy' && <g className="mascot__marks" fill="none" strokeWidth="3" strokeLinecap="round">
          <path d="M56 1l3-8M64 6l7-6M68 14l8-2" />
        </g>}
        {mood === 'sad' && <g className="mascot__marks mascot__marks--sad" fill="none" strokeWidth="2.6" strokeLinecap="round">
          <path d="M57 3l-2-7M64 7l3-6" />
          <path className="mascot__drop" d="M48 30q-4 6 0 8q4-2 0-8z" />
        </g>}
      </svg>
    </div>
  );
}
