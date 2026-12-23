import type { ReactNode, SVGProps } from 'react';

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
  return (
    <span role="img" aria-label="Saldo oculto" style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
      <span aria-hidden="true">R$</span>
      <svg width={size} height={size * 0.72} viewBox="5 1 54 46" aria-hidden="true">
        <CloudShape className="mascot__body" />
        <g className="mascot__face" fill="none" strokeWidth="2" strokeLinecap="round">
          <path d="M23.5 27q2.5 3 5 0M33.5 27q2.5 3 5 0M28.5 33q2.5 2 5 0" />
        </g>
      </svg>
    </span>
  );
}

export type Mood = 'calm' | 'happy' | 'sad' | 'busy' | 'focused';

const faces: Record<Mood, ReactNode> = {
  calm: (
    <>
      <circle cx="26" cy="28" r="1.6" />
      <circle cx="36" cy="28" r="1.6" />
      <path d="M28.5 33h5" />
    </>
  ),
  happy: (
    <>
      <path d="M24 28.5q2-2.5 4 0M34 28.5q2-2.5 4 0" />
      <path d="M27.5 32.5q3.5 3.5 7 0" />
    </>
  ),
  sad: (
    <>
      <circle cx="26" cy="28.5" r="1.6" />
      <circle cx="36" cy="28.5" r="1.6" />
      <path d="M27.5 35q3.5-3 7 0" />
    </>
  ),

  focused: (
    <>
      <path d="M23 24.5l5 2M39 24.5l-5 2" />
      <circle cx="26" cy="29" r="1.45" />
      <circle cx="36" cy="29" r="1.45" />
      <path d="M28.5 34h5" />
    </>
  ),
  busy: (
    <>
      <circle cx="26.5" cy="26.5" r="1.6" />
      <circle cx="36.5" cy="26.5" r="1.6" />
      <circle cx="31" cy="33" r="1.6" />
    </>
  ),
};

/** Mascote: aparece apenas em estados (vazio, carregando, sucesso, erro). */
export function Mascot({ mood, size = 96 }: { mood: Mood; size?: number }) {
  return (
    <div className={`mascot mascot--${mood}`} style={{ width: size }} aria-hidden="true">
      <svg viewBox="5 5 54 46" width={size}>
        <CloudShape className="mascot__body" />
        <g className="mascot__face" fill="none" strokeWidth="2" strokeLinecap="round">
          {faces[mood]}
        </g>
        {mood === 'sad' && <path className="mascot__drop" d="M31 43q-2 3 0 4.5q2-1.5 0-4.5z" />}
      </svg>
    </div>
  );
}
