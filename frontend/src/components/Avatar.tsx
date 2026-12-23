import { Logo } from './Cloud';

export function Avatar({ photo, size = 44 }: { photo: string | null; size?: number }) {
  return (
    <span className="avatar" style={{ width: size, height: size }} aria-hidden="true">
      {photo ? <img src={photo} alt="" /> : <Logo size={Math.round(size * .56)} />}
    </span>
  );
}
