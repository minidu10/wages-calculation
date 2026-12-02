// UI-side role handling. This only decides what to SHOW; the API enforces every rule itself.

export const ROLES = [
  'MAIN_HR',
  'WAGES_MAKER',
  'FINANCE_APPROVER',
  'SYSTEM_ADMIN',
  'PLACE_MANAGER',
  'TRANSPORT_MANAGER',
] as const
export type Role = (typeof ROLES)[number]

const HEAD_OFFICE: readonly Role[] = ['MAIN_HR', 'WAGES_MAKER', 'FINANCE_APPROVER']

export function rolesFromAccessToken(token: string | undefined): Role[] {
  try {
    const part = token?.split('.')[1]
    if (!part) return []
    const json = atob(part.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(part.length / 4) * 4, '='))
    const roles: unknown = JSON.parse(json)?.realm_access?.roles
    return Array.isArray(roles) ? ROLES.filter((r) => roles.includes(r)) : []
  } catch {
    return []
  }
}

export const can = {
  editMasterData: (r: Role[]) => r.includes('MAIN_HR') || r.includes('WAGES_MAKER'),
  editEmployees: (r: Role[]) => r.includes('MAIN_HR'),
  proposeRates: (r: Role[]) => r.includes('WAGES_MAKER'),
  reviewRates: (r: Role[]) => r.includes('FINANCE_APPROVER'),
}

export interface NavItem {
  path: string
  label: string
}

export function navFor(roles: Role[]): NavItem[] {
  const any = (allowed: readonly Role[]) => roles.some((r) => allowed.includes(r))
  const items: NavItem[] = [{ path: '/places', label: 'Places & Shifts' }]
  if (any([...HEAD_OFFICE, 'PLACE_MANAGER', 'TRANSPORT_MANAGER'])) items.push({ path: '/employees', label: 'Employees' })
  if (any([...HEAD_OFFICE, 'TRANSPORT_MANAGER'])) items.push({ path: '/vehicles', label: 'Vehicles' })
  if (any([...HEAD_OFFICE, 'PLACE_MANAGER', 'TRANSPORT_MANAGER'])) items.push({ path: '/holidays', label: 'Holidays' })
  if (any(HEAD_OFFICE)) items.push({ path: '/rates', label: 'Rates (Maker-Checker)' })
  return items
}
