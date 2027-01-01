import type { ComponentPropsWithoutRef } from "react";
import { formatAmount, parseBRL } from "../money";

type Props = Omit<
  ComponentPropsWithoutRef<"input">,
  "value" | "onChange" | "onPaste" | "inputMode"
> & {
  value: string;
  onValueChange: (value: string) => void;
};

/** Banking-style field: every typed digit moves the value one cent position. */
export function maskMoneyInput(text: string): string {
  if (!/^[0-9.,]*$/.test(text)) return "";
  const digits = text.replace(/\D/g, "").replace(/^0+(?=\d)/, "");
  if (!digits) return "";
  // Keep out-of-range values visible so operation validation can explain the limit.
  if (digits.length > 15) return "";
  return formatAmount(Number(digits));
}

export function MoneyInput({ value, onValueChange, ...props }: Props) {
  return (
    <input
      {...props}
      value={value}
      inputMode="numeric"
      onChange={(e) => onValueChange(maskMoneyInput(e.currentTarget.value))}
      onPaste={(e) => {
        if (props.readOnly || props.disabled) return;
        e.preventDefault();
        const pasted = parseBRL(e.clipboardData.getData("text"));
        onValueChange(pasted === null ? "" : formatAmount(pasted));
      }}
    />
  );
}
