// Shapes returned by the backend (see backend controllers). Money in cents, times in seconds.

export type CostMode = 'ADDITIVE' | 'COST_INCLUSIVE'
export type PayCycle = 'DAILY' | 'WEEKLY' | 'MONTHLY'
export type VehicleClass = 'LQ' | 'LP' | 'LN_LJ'
export type ApprovalStatus = 'PENDING' | 'APPROVED' | 'REJECTED'

export interface Place {
  id: number
  code: string
  name: string
  costMode: CostMode
  active: boolean
}

export interface ShiftRule {
  id: number
  placeId: number
  shiftCode: string
  startSec: number
  endSec: number
  unpaidBreakSec: number
  autoCutBufferSec: number
  effectiveFrom: string
  editable: boolean
}

export interface Employee {
  epfNo: string
  fullName: string
  homePlaceId: number
  payCycle: PayCycle
  designation: string | null
  bankCode: string | null
  bankBranchCode: string | null
  active: boolean
  nicMasked: string | null
  bankAccountMasked: string | null
}

export interface Page<T> {
  items: T[]
  page: number
  size: number
  total: number
}

export interface Vehicle {
  regNo: string
  vehicleClass: VehicleClass
  modelCode: string | null
  dryKgCap: number | null
  wetLiterCap: number | null
  active: boolean
}

export interface Holiday {
  holidayDate: string
  name: string
  holidayType: 'POYA' | 'PUBLIC' | 'MERCANTILE' | 'COMPANY'
  otMultiplierNum: number
  otMultiplierDen: number
  editable: boolean
}

export interface Review {
  status: ApprovalStatus
  proposedBy: string
  proposedAt: string | null
  reviewedBy: string | null
  reviewedAt: string | null
  reviewNote: string | null
  rowVersion: number
}

export interface JobRate {
  id: number
  jobCode: string
  placeId: number
  sectionTimerGroup: string
  description: string | null
  basicCents: number
  allowanceCents: number
  fullDailyCents: number
  costMode: CostMode
  otMultiplierNum: number
  otMultiplierDen: number
  epfEligible: boolean
  effectiveFrom: string
  review: Review
}

export interface TransportRate {
  id: number
  rateCode: string
  variant: string | null
  payStructure: string
  description: string | null
  placeId: number | null
  routeCode: string | null
  kmMin: number | null
  kmMax: number | null
  material: 'DRY' | 'WET' | null
  vehicleClass: VehicleClass | null
  crewRole: 'DRIVER' | 'HELPER' | 'CREW_POOL' | null
  unit: string
  rateCentsNum: number
  rateCentsDen: number
  epfNo: string | null
  epfEligible: boolean
  effectiveFrom: string
  review: Review
}

export interface ExtraWorkRate {
  id: number
  taskCode: string
  variant: string | null
  placeId: number | null
  payType: 'TEAM_POOL' | 'PIECE_RATE' | 'HOURLY'
  description: string | null
  poolCents: number | null
  pieceUnit: string | null
  rateCentsNum: number | null
  rateCentsDen: number | null
  epfEligible: boolean
  effectiveFrom: string
  review: Review
}
