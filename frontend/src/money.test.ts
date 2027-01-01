import { describe, expect, it } from "vitest";
import {
  MAX_CENTS,
  checkAmount,
  formatAmount,
  formatBRL,
  parseBRL,
} from "./money";

describe("formatBRL", () => {
  it.each([
    [0, "R$ 0,00"],
    [5, "R$ 0,05"],
    [10, "R$ 0,10"],
    [1050, "R$ 10,50"],
    [100000, "R$ 1.000,00"],
    [123456789, "R$ 1.234.567,89"],
    [MAX_CENTS, "R$ 21.474.836,47"],
    [-2500, "-R$ 25,00"],
  ])("%i → %s", (cents, expected) => {
    expect(formatBRL(cents)).toBe(expected.replace(" ", " "));
  });

  it("recusa valores não inteiros", () => {
    expect(() => formatBRL(10.5)).toThrow(RangeError);
  });

  it("formatAmount omite o símbolo", () => {
    expect(formatAmount(123456)).toBe("1.234,56");
  });
});

describe("parseBRL", () => {
  it.each([
    ["10", 1000],
    ["10,5", 1050],
    ["10,50", 1050],
    ["0,01", 1],
    [",99", 99],
    ["1.234,56", 123456],
    ["1.000", 100000],
    ["1.234.567,89", 123456789],
    ["10.5", 1050],
    ["10.50", 1050],
    ["R$ 25,90", 2590],
    ["r$10", 1000],
    ["  7 ", 700],
    ["21.474.836,47", MAX_CENTS],
  ])('"%s" → %i centavos', (input, expected) => {
    expect(parseBRL(input)).toBe(expected);
  });

  // Casos em que float erraria: 0,29 * 100 = 28.999999999999996 e 1,15 * 100 = 114.99999999999999.
  it.each([
    ["0,29", 29],
    ["1,15", 115],
    ["4,35", 435],
    ["1.005,07", 100507],
  ])('sem erro de arredondamento: "%s" → %i', (input, expected) => {
    expect(parseBRL(input)).toBe(expected);
  });

  it.each([
    "",
    "abc",
    "10,999",
    "1,2,3",
    "12.34.56",
    "1.23,00",
    "10,-5",
    "-10",
    "1e3",
    "10 reais",
    ",",
  ])('recusa "%s"', (input) => {
    expect(parseBRL(input)).toBeNull();
  });

  it("ida e volta com formatAmount", () => {
    for (const cents of [
      1,
      99,
      100,
      1050,
      99999,
      100000,
      123456789,
      MAX_CENTS,
    ]) {
      expect(parseBRL(formatAmount(cents))).toBe(cents);
    }
  });
});

describe("checkAmount", () => {
  it("aceita valores dentro do limite", () => {
    expect(checkAmount(1)).toBeNull();
    expect(checkAmount(MAX_CENTS)).toBeNull();
  });

  it("explica cada recusa", () => {
    expect(checkAmount(null)).toMatch(/valor válido/);
    expect(checkAmount(0)).toMatch(/maior que zero/);
    expect(checkAmount(MAX_CENTS + 1)).toMatch(/máximo/);
  });
});
