import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

// Verificações estáticas do CSS. Não substituem ver a tela, mas pegam regressões comuns.
const css = readFileSync(new URL("./styles.css", import.meta.url), "utf8");

function hue(r: number, g: number, b: number) {
  const [rn, gn, bn] = [r / 255, g / 255, b / 255];
  const max = Math.max(rn, gn, bn);
  const min = Math.min(rn, gn, bn);
  const l = (max + min) / 2;
  const d = max - min;
  if (d === 0) return { h: 0, s: 0, l };
  const s = d / (1 - Math.abs(2 * l - 1));
  let h =
    max === rn
      ? ((gn - bn) / d) % 6
      : max === gn
        ? (bn - rn) / d + 2
        : (rn - gn) / d + 4;
  h = (h * 60 + 360) % 360;
  return { h, s, l };
}

function colors(): { text: string; rgb: [number, number, number] }[] {
  const found: { text: string; rgb: [number, number, number] }[] = [];
  for (const [text, hex] of css.matchAll(/#([0-9a-f]{6}|[0-9a-f]{3})\b/gi)) {
    const full = hex.length === 3 ? [...hex].map((c) => c + c).join("") : hex;
    found.push({
      text,
      rgb: [0, 2, 4].map((i) => parseInt(full.slice(i, i + 2), 16)) as [
        number,
        number,
        number,
      ],
    });
  }
  for (const [text, r, g, b] of css.matchAll(/rgb\((\d+) (\d+) (\d+)/g)) {
    found.push({ text, rgb: [Number(r), Number(g), Number(b)] });
  }
  return found;
}

describe("estilos", () => {
  it("não usa amarelo nem laranja", () => {
    const warm = colors().filter(({ rgb }) => {
      const { h, s, l } = hue(...rgb);
      return h >= 15 && h <= 75 && s > 0.15 && l > 0.08 && l < 0.97;
    });
    expect(warm.map((c) => c.text)).toEqual([]);
  });

  it("a coluna ocupa toda a largura de celulares grandes (até 440px)", () => {
    const maxWidth = /\.screen\s*\{[^}]*max-width:\s*(\d+)px/.exec(css);
    expect(Number(maxWidth?.[1])).toBeGreaterThanOrEqual(440);
  });

  it("nenhuma largura fixa passa de 320px", () => {
    // Ignora media queries, como "(min-width: 640px)".
    const fixed = [
      ...css.matchAll(/(?<![-\w(])(?:min-)?width:\s*(\d+)px/g),
    ].map((m) => Number(m[1]));
    expect(fixed.filter((w) => w > 320)).toEqual([]);
  });

  it("a barra da Home acompanha a rolagem com fundo opaco e respeita o notch", () => {
    const bar = /\.home__bar\s*\{([^}]*)\}/.exec(css)?.[1] ?? "";
    expect(bar).toMatch(/position:\s*sticky/);
    expect(bar).toMatch(/top:\s*0/);
    expect(bar).toMatch(/z-index:\s*\d+/);
    expect(bar).toMatch(/background:\s*var\(--mist\)/);
    expect(bar).toMatch(/padding:\s*var\(--pad-top\)/);
    expect(css).toMatch(/--pad-top:\s*max\(16px, env\(safe-area-inset-top\)\)/);
  });

  it("suaviza a entrada de sucesso e falha, respeitando a redução de movimento", () => {
    expect(css).toMatch(
      /result--success > :not\(\.mascot\),\s*\.result--failure > :not\(\.mascot\)\s*\{\s*animation: result-reveal/,
    );
    expect(css).toMatch(/animation: result-wave 1\.25s/);
    expect(css).toMatch(
      /@media \(prefers-reduced-motion: reduce\)\s*\{\s*\*,\s*\*::before,\s*\*::after\s*\{\s*animation: none !important/,
    );
  });

  it("uses five shrinking bottom navigation items and wrapping score values", () => {
    const nav = /\.bottom-nav\s*\{([^}]*)\}/.exec(css)?.[1] ?? "";
    expect(nav).toMatch(
      /grid-template-columns:\s*repeat\(5,\s*minmax\(0,\s*1fr\)\)/,
    );
    expect(css).toMatch(
      /\.credit-screen \.details > div\s*\{[^}]*grid-template-columns:\s*minmax\(0,\s*1fr\)\s+minmax\(0,\s*1\.15fr\)/,
    );
    expect(css).toMatch(/\.pix-paste-input\s*\{[^}]*resize:\s*none/);
  });
  it("grades de atalhos encolhem sem estourar em 320px", () => {
    expect(css).toMatch(
      /grid-template-columns:\s*repeat\(4,\s*minmax\(0,\s*1fr\)\)/,
    );
    expect(css).toMatch(/@media \(max-width: 359px\)/);
    expect(css).toMatch(/\.balance__value\s*\{[^}]*font-size:\s*clamp\(/);
  });
});
