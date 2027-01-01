// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { useState } from "react";
import { afterEach, describe, expect, it } from "vitest";
import { MoneyInput } from "./MoneyInput";
import { parseBRL } from "../money";

function Harness() {
  const [value, setValue] = useState("");
  return (
    <MoneyInput aria-label="Valor" value={value} onValueChange={setValue} />
  );
}
afterEach(cleanup);
describe("MoneyInput", () => {
  it("formata centavos e milhares imediatamente, sem perder o foco", () => {
    render(<Harness />);
    const input = screen.getByRole("textbox", {
      name: "Valor",
    }) as HTMLInputElement;
    input.focus();
    for (const [digit, expected] of [
      ["5", "0,05"],
      ["0", "0,50"],
      ["0", "5,00"],
      ["0", "50,00"],
      ["0", "500,00"],
      ["0", "5.000,00"],
    ]) {
      fireEvent.change(input, { target: { value: input.value + digit } });
      expect(input.value).toBe(expected);
      expect(document.activeElement).toBe(input);
    }
    expect(parseBRL(input.value)).toBe(500000);
    fireEvent.change(input, { target: { value: input.value.slice(0, -1) } });
    expect(input.value).toBe("500,00");
    fireEvent.change(input, { target: { value: "" } });
    expect(input.value).toBe("");
  });
  it("cola valores brasileiros sem alterar a quantia", () => {
    render(<Harness />);
    const input = screen.getByRole("textbox", {
      name: "Valor",
    }) as HTMLInputElement;
    fireEvent.paste(input, { clipboardData: { getData: () => "R$ 1.234,56" } });
    expect(input.value).toBe("1.234,56");
    fireEvent.paste(input, { clipboardData: { getData: () => "12,5" } });
    expect(input.value).toBe("12,50");
    fireEvent.paste(input, { clipboardData: { getData: () => "12,345" } });
    expect(input.value).toBe("");
  });
});
