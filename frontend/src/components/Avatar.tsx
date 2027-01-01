import { Icon } from "./Icon";

export function Avatar({
  photo,
  size = 44,
}: {
  photo: string | null;
  size?: number;
}) {
  return (
    <span
      className="avatar"
      style={{ width: size, height: size }}
      aria-hidden="true"
    >
      {photo ? (
        <img src={photo} alt="" />
      ) : (
        <Icon name="user" size={Math.round(size * 0.56)} />
      )}
    </span>
  );
}
