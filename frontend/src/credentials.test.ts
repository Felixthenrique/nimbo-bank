import { describe, expect, it } from "vitest";
import {
  emailFromName,
  emailProblem,
  nameProblem,
  normalizeEmail,
  normalizeName,
  passwordProblem,
} from "./credentials";

describe("credenciais fictícias (mesmas regras do servidor)", () => {
  it("normaliza e-mail e nome", () => {
    expect(normalizeEmail("  Lia.Cirro@NIMBO.test ")).toBe(
      "lia.cirro@nimbo.test",
    );
    expect(normalizeName("  Lia   Cirro ")).toBe("Lia Cirro");
  });

  it("gera endereço interno pelo primeiro nome, sem acentos e com limite de 40 caracteres", () => {
    expect(emailFromName("  João   Félix ")).toBe("joao@nimbo.com");
    expect(emailFromName("Ana D’Ávila")).toBe("ana@nimbo.com");
    expect(emailFromName("   ")).toBe("");
    expect(emailFromName("a".repeat(70))).toBe(`${"a".repeat(40)}@nimbo.com`);
  });

  it.each([
    "lia@nimbo.com",
    "lia@nimbo.test",
    "lia.cirro-2@nimbo.test",
    " LIA@NIMBO.TEST ",
  ])('aceita o e-mail "%s"', (email) => {
    expect(emailProblem(email)).toBeNull();
  });

  it.each([
    "",
    "lia@gmail.com",
    "lia@nimbo.test.br",
    ".lia@nimbo.test",
    "li..a@nimbo.test",
    `${"a".repeat(41)}@nimbo.test`,
  ])('recusa o e-mail "%s"', (email) => {
    expect(emailProblem(email)).not.toBeNull();
  });

  it.each(["Lia Cirro", "Tomás D'Ávila", "Ana-Lu", "Jo"])(
    'aceita o nome "%s"',
    (name) => {
      expect(nameProblem(name)).toBeNull();
    },
  );

  it.each(["L", "1Lia", "Lia <b>", "x".repeat(61), "   "])(
    'recusa o nome "%s"',
    (name) => {
      expect(nameProblem(name)).not.toBeNull();
    },
  );

  it("senha: tamanho em caracteres e no máximo 72 bytes", () => {
    expect(passwordProblem("Nuvem!12", "lia@nimbo.test")).toBeNull();
    expect(passwordProblem("curta-1", "lia@nimbo.test")).toMatch(/8 a 16/);
    expect(passwordProblem("a".repeat(16), "lia@nimbo.test")).toBeNull();
    expect(passwordProblem("a".repeat(17), "lia@nimbo.test")).toMatch(/8 a 16/);
    expect(passwordProblem("🌧".repeat(16), "lia@nimbo.test")).toBeNull();
    expect(passwordProblem("🌧".repeat(17), "lia@nimbo.test")).toMatch(
      /8 a 16/,
    );
  });

  it("senha não pode ser só números, ter quebra de linha nem repetir o e-mail", () => {
    expect(passwordProblem("1234567890", "lia@nimbo.test")).toMatch(
      /só números/,
    );
    expect(passwordProblem("Nuvem\n12", "lia@nimbo.test")).toMatch(
      /quebras de linha/,
    );
    expect(passwordProblem("          ", "lia@nimbo.test")).not.toBeNull();
    expect(passwordProblem("Lia@nimbo.test", "lia@nimbo.test")).toMatch(
      /próprio e-mail/,
    );
  });
});
