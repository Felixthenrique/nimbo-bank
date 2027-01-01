import type { ReactNode } from "react";

/** The primary navigation already provides a way back to the home tab. */
export function TabHeading({
  title,
  action,
}: {
  title: string;
  action?: ReactNode;
}) {
  return (
    <header className="tab-heading">
      <h1>{title}</h1>
      {action}
    </header>
  );
}
