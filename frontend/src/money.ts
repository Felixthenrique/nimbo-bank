// Mesmo limite do backend: os saldos são int de 32 bits em centavos.
export const MAX_CENTS = 2_147_483_647;

/** Formata centavos inteiros como "R$ 1.234,56" sem passar por ponto flutuante. */
export function formatBRL(cents: number): string {
  if (!Number.isSafeInteger(cents))
    throw new RangeError(`Valor inválido: ${cents}`);
  const sign = cents < 0 ? "-" : "";
  const digits = String(Math.abs(cents)).padStart(3, "0");
  const reais = digits.slice(0, -2).replace(/\B(?=(\d{3})+(?!\d))/g, ".");
  return `${sign}R$ ${reais},${digits.slice(-2)}`;
}

/** Igual a formatBRL, mas sem o prefixo "R$" (para campos de digitação). */
export function formatAmount(cents: number): string {
  return formatBRL(cents).replace(/^(-?)R\$ /, "$1");
}

/**
 * Converte o texto digitado em centavos. Retorna null se o valor não for claro.
 *
 * Aceita "1.234,56", "1234,5", "R$ 10", e também "10.50" (teclados em inglês).
 * Um ponto seguido de exatamente três dígitos é lido como separador de milhar,
 * como "1.000"; com uma ou duas casas, é lido como decimal. Mais de duas casas
 * decimais é recusado em vez de arredondado.
 */
export function parseBRL(input: string): number | null {
  const text = input.replace(/\s| /g, "").replace(/^R\$/i, "");
  if (text === "") return null;

  let whole: string;
  let fraction = "";

  if (text.includes(",")) {
    const parts = text.split(",");
    if (parts.length !== 2) return null;
    [whole, fraction] = parts;
    if (!isGrouped(whole)) return null;
    whole = whole.replace(/\./g, "");
  } else if (/^\d+\.\d{1,2}$/.test(text)) {
    [whole, fraction] = text.split(".");
  } else if (isGrouped(text)) {
    whole = text.replace(/\./g, "");
  } else {
    return null;
  }

  if (!/^\d*$/.test(fraction) || fraction.length > 2) return null;
  if (whole === "" && fraction === "") return null;

  // Montamos o número de centavos como texto para não depender de float.
  const cents = Number((whole || "0") + fraction.padEnd(2, "0"));
  return Number.isSafeInteger(cents) ? cents : null;
}

// Dígitos puros ou milhares separados por ponto ("1.234.567").
function isGrouped(value: string): boolean {
  return /^\d*$/.test(value) || /^\d{1,3}(\.\d{3})+$/.test(value);
}

/** Valida um valor para operação, com a mensagem a mostrar ao usuário. */
export function checkAmount(cents: number | null): string | null {
  if (cents === null) return "Digite um valor válido, como 25,90.";
  if (cents <= 0) return "O valor precisa ser maior que zero.";
  if (cents > MAX_CENTS) return `O valor máximo é ${formatBRL(MAX_CENTS)}.`;
  return null;
}
