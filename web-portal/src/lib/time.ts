// Clock times are INT seconds from local midnight (spec §4.1). Night shifts are normalised by +86400.

const HHMM_RE = /^([01]?\d|2[0-3]):([0-5]\d)$/

/** "08:30" -> 30600; null if invalid. */
export function parseHHMM(input: string): number | null {
  const m = HHMM_RE.exec(input.trim())
  if (!m) return null
  return Number(m[1]) * 3600 + Number(m[2]) * 60
}

/** 30600 -> "08:30"; 108000 -> "06:00 (+1d)". */
export function formatSeconds(sec: number): string {
  const day = Math.floor(sec / 86400)
  const rem = sec % 86400
  const hh = String(Math.floor(rem / 3600)).padStart(2, '0')
  const mm = String(Math.floor((rem % 3600) / 60)).padStart(2, '0')
  return `${hh}:${mm}${day > 0 ? ` (+${day}d)` : ''}`
}

/** Shift window from two clock entries; an end at/before the start means the shift ends next day. */
export function shiftWindow(start: string, end: string): { startSec: number; endSec: number } | null {
  const s = parseHHMM(start)
  const e = parseHHMM(end)
  if (s == null || e == null) return null
  return { startSec: s, endSec: e > s ? e : e + 86400 }
}

export function minutesToSeconds(input: string): number | null {
  return /^\d{1,4}$/.test(input.trim()) ? Number(input.trim()) * 60 : null
}
