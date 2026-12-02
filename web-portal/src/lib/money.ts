// Money helpers. Amounts are integer CENTS end to end; conversion to/from rupee text is done with
// string and BigInt arithmetic only — never floating point (spec §4.1).

const RUPEES_RE = /^(\d{1,12})(?:\.(\d{1,2}))?$/
const RATE_RE = /^(\d{1,12})(?:\.(\d{1,8}))?$/

function stripGrouping(input: string): string {
  return input.trim().replace(/^rs\.?\s*/i, '').replace(/,/g, '')
}

/** "2,080.5" -> 208050. Returns null when the text is not a valid amount with <= 2 decimals. */
export function parseRupeesToCents(input: string): number | null {
  const m = RUPEES_RE.exec(stripGrouping(input))
  if (!m) return null
  const whole = m[1] ?? '0'
  const frac = (m[2] ?? '').padEnd(2, '0')
  const cents = BigInt(whole) * 100n + BigInt(frac)
  return cents <= BigInt(Number.MAX_SAFE_INTEGER) ? Number(cents) : null
}

function gcd(a: bigint, b: bigint): bigint {
  while (b !== 0n) [a, b] = [b, a % b]
  return a === 0n ? 1n : a
}

/**
 * Per-unit rate in rupees (may be tiny, e.g. "0.013") -> exact cents fraction in lowest terms.
 * "0.013" -> {num: 13, den: 10} (1.3 cents); "1.42" -> {num: 142, den: 1}.
 */
export function parseRupeeRateToCentsFraction(input: string): { num: number; den: number } | null {
  const m = RATE_RE.exec(stripGrouping(input))
  if (!m) return null
  const fracDigits = m[2] ?? ''
  let num = BigInt((m[1] ?? '0') + fracDigits) // rupees * 10^scale
  let den = 10n ** BigInt(fracDigits.length)
  num *= 100n // to cents
  const g = gcd(num, den)
  num /= g
  den /= g
  if (num > BigInt(Number.MAX_SAFE_INTEGER) || den > BigInt(Number.MAX_SAFE_INTEGER)) return null
  return { num: Number(num), den: Number(den) }
}

/** 208050 -> "2,080.50" (no currency prefix). */
export function formatCents(cents: number): string {
  const negative = cents < 0
  const digits = BigInt(Math.abs(Math.trunc(cents))).toString().padStart(3, '0')
  const whole = digits.slice(0, -2).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  return `${negative ? '-' : ''}${whole}.${digits.slice(-2)}`
}

export function formatRs(cents: number | null | undefined): string {
  return cents == null ? '' : `Rs ${formatCents(cents)}`
}

/** Cents fraction -> rupee text with as many decimals as needed (exact), e.g. 13/10 -> "0.013". */
export function formatCentsFractionAsRupees(num: number, den: number): string {
  const n = BigInt(num)
  const d = BigInt(den) * 100n // rupees = num / (den * 100)
  for (let k = 0; k <= 12; k++) {
    const scale = 10n ** BigInt(k)
    if ((n * scale) % d === 0n) {
      const scaled = ((n * scale) / d).toString().padStart(k + 1, '0')
      const whole = scaled.slice(0, scaled.length - k).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
      const frac = scaled.slice(scaled.length - k).padEnd(2, '0')
      return `${whole}.${frac}`
    }
  }
  return `${num}/${den} cents`
}

/** Employer EPF 12% + ETF 3% of basic, each rounded HALF_UP — mirrors the backend Money class. */
export function employerStatutoryCents(basicCents: number): number {
  const pct = (c: bigint, p: bigint) => (c * p + 50n) / 100n
  const b = BigInt(basicCents)
  return Number(pct(b, 12n) + pct(b, 3n))
}
