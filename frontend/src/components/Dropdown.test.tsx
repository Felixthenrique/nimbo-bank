// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { useState } from "react";
import { afterEach, describe, expect, it } from "vitest";
import { Dropdown } from "./Dropdown";

afterEach(cleanup);

function Field() {
  const [value, setValue] = useState("12");
  return (
    <Dropdown
      label="Parcelas"
      value={value}
      options={[
        { value: "3", label: "3 parcelas" },
        { value: "12", label: "12 parcelas" },
        { value: "24", label: "24 parcelas" },
      ]}
      onChange={setValue}
    />
  );
}
describe("Dropdown", () => {
  it("opens with the selected item focused, supports keyboard selection and closes", () => {
    render(<Field />);
    const trigger = screen.getByRole("button", {
      name: /Parcelas 12 parcelas/i,
    });
    fireEvent.click(trigger);
    const selected = screen.getByRole("option", { name: "12 parcelas" });
    expect(selected.getAttribute("aria-selected")).toBe("true");
    expect(document.activeElement).toBe(selected);
    fireEvent.keyDown(selected, { key: "End" });
    const last = screen.getByRole("option", { name: "24 parcelas" });
    expect(document.activeElement).toBe(last);
    fireEvent.click(last);
    expect(screen.queryByRole("listbox")).toBeNull();
    expect(
      screen.getByRole("button", { name: /Parcelas 24 parcelas/i }),
    ).toBeTruthy();
    fireEvent.click(trigger);
    fireEvent.keyDown(screen.getByRole("option", { name: "24 parcelas" }), {
      key: "Escape",
    });
    expect(screen.queryByRole("listbox")).toBeNull();
    expect(document.activeElement).toBe(trigger);
  });
});
