/**
 * Presentation-only digits derived from an authorized synthetic identifier.
 * The leading zeroes are not a payment-network issuer prefix and the final
 * digit deliberately fails Luhn. No usable card or CVV is generated.
 */
export function illustrativeCardDetails(identifier: string, accountId: string) {
  let hash = 2166136261;
  for (const char of identifier + accountId) {
    hash = Math.imul(hash ^ char.charCodeAt(0), 16777619) >>> 0;
  }
  const middle = String(hash).padStart(10, "0") + (hash % 10);
  const prefix = "0000" + middle;
  const sum = [...prefix].reduce((total, char, i) => {
    const n = Number(char) * (i % 2 === 0 ? 2 : 1);
    return total + (n > 9 ? n - 9 : n);
  }, 0);
  const invalidCheckDigit = (11 - (sum % 10)) % 10;
  const number = (prefix + invalidCheckDigit).replace(/.{4}(?=.)/g, "$& ");
  return { number, cvv: String((hash % 900) + 100) };
}
