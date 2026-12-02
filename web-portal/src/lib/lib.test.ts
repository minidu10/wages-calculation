import { describe, expect, it } from 'vitest'
import {
  employerStatutoryCents,
  formatCents,
  formatCentsFractionAsRupees,
  parseRupeeRateToCentsFraction,
  parseRupeesToCents,
} from './money'
import { formatSeconds, parseHHMM, shiftWindow } from './time'
import { navFor, rolesFromAccessToken } from './roles'

describe('money (no floating point)', () => {
  it('parses rupee text to integer cents exactly', () => {
    expect(parseRupeesToCents('2080')).toBe(208000)
    expect(parseRupeesToCents('Rs 2,080.5')).toBe(208050)
    expect(parseRupeesToCents('399.38')).toBe(39938)
    expect(parseRupeesToCents('0.1')).toBe(10) // 0.1 is not representable as a float; still exact here
    expect(parseRupeesToCents('1.005')).toBeNull() // sub-cent amounts are not money
    expect(parseRupeesToCents('-5')).toBeNull()
    expect(parseRupeesToCents('abc')).toBeNull()
  })

  it('parses tiny per-unit rates to exact cent fractions', () => {
    expect(parseRupeeRateToCentsFraction('0.013')).toEqual({ num: 13, den: 10 }) // BGA20
    expect(parseRupeeRateToCentsFraction('0.143')).toEqual({ num: 143, den: 10 }) // BGT30
    expect(parseRupeeRateToCentsFraction('1.42')).toEqual({ num: 142, den: 1 })
    expect(parseRupeeRateToCentsFraction('0.5')).toEqual({ num: 50, den: 1 })
  })

  it('formats cents and fractions back to rupees exactly', () => {
    expect(formatCents(208000)).toBe('2,080.00')
    expect(formatCents(5)).toBe('0.05')
    expect(formatCents(123456789)).toBe('1,234,567.89')
    expect(formatCentsFractionAsRupees(13, 10)).toBe('0.013')
    expect(formatCentsFractionAsRupees(142, 1)).toBe('1.42')
    expect(formatCentsFractionAsRupees(1, 3)).toBe('1/3 cents')
  })

  it('matches backend statutory rounding', () => {
    expect(employerStatutoryCents(120000)).toBe(18000)
    expect(employerStatutoryCents(12345)).toBe(1481 + 370)
  })
})

describe('time (INT seconds)', () => {
  it('converts clock text', () => {
    expect(parseHHMM('08:00')).toBe(28800)
    expect(parseHHMM('18:30')).toBe(66600)
    expect(parseHHMM('24:00')).toBeNull()
    expect(formatSeconds(66600)).toBe('18:30')
    expect(formatSeconds(108000)).toBe('06:00 (+1d)')
  })

  it('normalises night shifts', () => {
    expect(shiftWindow('22:00', '06:00')).toEqual({ startSec: 79200, endSec: 108000 })
    expect(shiftWindow('08:00', '17:00')).toEqual({ startSec: 28800, endSec: 61200 })
  })
})

describe('roles', () => {
  const token = (claims: object) =>
    `x.${btoa(JSON.stringify(claims)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')}.y`

  it('reads known realm roles from the access token', () => {
    expect(rolesFromAccessToken(token({ realm_access: { roles: ['WAGES_MAKER', 'MFA_REQUIRED', 'x'] } }))).toEqual([
      'WAGES_MAKER',
    ])
    expect(rolesFromAccessToken('garbage')).toEqual([])
  })

  it('shows navigation by role', () => {
    expect(navFor(['FINANCE_APPROVER']).map((n) => n.path)).toContain('/rates')
    expect(navFor(['SYSTEM_ADMIN']).map((n) => n.path)).toEqual(['/places'])
    expect(navFor(['PLACE_MANAGER']).map((n) => n.path)).not.toContain('/rates')
  })
})
