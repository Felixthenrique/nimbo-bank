import { describe, expect, it } from "vitest";
import { illustrativeCardDetails } from "./demoCard";

describe("illustrative card details", () => {
  it("formats stable, display-only digits that cannot pass card validation", () => {
    for (const id of [
      "NIMBO-DEMO-836E",
      "NIMBO-DEMO-A123",
      "NIMBO-DEMO-0000",
    ]) {
      const { number, cvv } = illustrativeCardDetails(id, "example-account");
      expect(number).toMatch(/^0000 \d{4} \d{4} \d{4}$/);
      expect(cvv).toMatch(/^\d{3}$/);
      const digits = number.replaceAll(" ", "");
      const luhn = [...digits].reduce((total, digit, i) => {
        const n = Number(digit) * (i % 2 === 0 ? 2 : 1);
        return total + (n > 9 ? n - 9 : n);
      }, 0);
      expect(luhn % 10).not.toBe(0);
      expect(illustrativeCardDetails(id, "example-account")).toEqual({
        number,
        cvv,
      });
    }
  });
});
