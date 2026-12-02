import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useApi } from '../lib/api'
import { can, type Role } from '../lib/roles'
import type { ApprovalStatus, CostMode, ExtraWorkRate, JobRate, Place, Review, TransportRate } from '../lib/types'
import {
  employerStatutoryCents,
  formatCentsFractionAsRupees,
  formatRs,
  parseRupeeRateToCentsFraction,
  parseRupeesToCents,
} from '../lib/money'
import { DataTable, columnsFor } from '../components/DataTable'
import { ErrorBox, Field, Section, StatusBadge } from '../components/ui'

type Kind = 'job' | 'transport' | 'extra-work'
type AnyRate = { id: number; review: Review }

const TABS: { kind: Kind; label: string }[] = [
  { kind: 'job', label: 'Job codes (LW…)' },
  { kind: 'transport', label: 'Transport (BGT)' },
  { kind: 'extra-work', label: 'Extra work (BGA)' },
]

export function RatesPage({ roles, username }: { roles: Role[]; username: string }) {
  const [kind, setKind] = useState<Kind>('job')
  const [status, setStatus] = useState<ApprovalStatus | ''>(can.reviewRates(roles) ? 'PENDING' : '')
  const [code, setCode] = useState('')
  const ctx: Ctx = { roles, username, status, code }
  return (
    <>
      <div className="tabs">
        {TABS.map((t) => (
          <button key={t.kind} className={t.kind === kind ? 'tab active' : 'tab'} onClick={() => setKind(t.kind)}>
            {t.label}
          </button>
        ))}
        <span className="spacer" />
        <input placeholder="Code starts with…" value={code} onChange={(e) => setCode(e.target.value.toUpperCase())} />
        <select value={status} onChange={(e) => setStatus(e.target.value as ApprovalStatus | '')}>
          <option value="">All statuses</option>
          <option value="PENDING">Pending review</option>
          <option value="APPROVED">Approved</option>
          <option value="REJECTED">Rejected</option>
        </select>
      </div>
      {kind === 'job' ? <JobRates ctx={ctx} /> : kind === 'transport' ? <TransportRates ctx={ctx} /> : <ExtraWorkRates ctx={ctx} />}
    </>
  )
}

interface Ctx {
  roles: Role[]
  username: string
  status: ApprovalStatus | ''
  code: string
}

// ---------------------------------------------------------------------------- shared workflow

function useRates<T>(kind: Kind, ctx: Ctx) {
  const api = useApi()
  const params = new URLSearchParams()
  if (ctx.status) params.set('status', ctx.status)
  if (ctx.code) params.set('code', ctx.code)
  return useQuery({ queryKey: ['rates', kind, params.toString()], queryFn: () => api.get<T[]>(`/api/v1/rates/${kind}?${params}`) })
}

function useWorkflow(kind: Kind) {
  const api = useApi()
  const qc = useQueryClient()
  const done = () => void qc.invalidateQueries({ queryKey: ['rates', kind] })
  return {
    approve: useMutation({
      mutationFn: (r: AnyRate) => api.post(`/api/v1/rates/${kind}/${r.id}/approve`, { rowVersion: r.review.rowVersion }),
      onSuccess: done,
    }),
    reject: useMutation({
      mutationFn: ({ r, note }: { r: AnyRate; note: string }) =>
        api.post(`/api/v1/rates/${kind}/${r.id}/reject`, { rowVersion: r.review.rowVersion, note }),
      onSuccess: done,
    }),
    withdraw: useMutation({
      mutationFn: (r: AnyRate) => api.del(`/api/v1/rates/${kind}/${r.id}?rowVersion=${r.review.rowVersion}`),
      onSuccess: done,
    }),
    save: useMutation({
      mutationFn: ({ id, body }: { id: number | null; body: object }) =>
        id == null ? api.post(`/api/v1/rates/${kind}`, body) : api.put(`/api/v1/rates/${kind}/${id}`, body),
      onSuccess: done,
    }),
  }
}

type Workflow = ReturnType<typeof useWorkflow>

function ReviewCell({ rate, ctx, wf, onEdit, summary }: {
  rate: AnyRate; ctx: Ctx; wf: Workflow; onEdit: () => void; summary: string
}) {
  const r = rate.review
  if (r.status !== 'PENDING') {
    return (
      <span className="muted" title={r.reviewNote ?? ''}>
        by {r.reviewedBy}
        {r.reviewNote ? ` — ${r.reviewNote}` : ''}
      </span>
    )
  }
  const mine = r.proposedBy === ctx.username
  return (
    <div className="row-actions">
      <span className="muted">proposed by {r.proposedBy}</span>
      {mine && can.proposeRates(ctx.roles) ? (
        <>
          <button onClick={onEdit}>Edit</button>
          <button onClick={() => window.confirm('Withdraw this proposal?') && wf.withdraw.mutate(rate)}>Withdraw</button>
        </>
      ) : null}
      {!mine && can.reviewRates(ctx.roles) ? (
        <>
          <button className="primary" onClick={() => window.confirm(`Approve ${summary}?`) && wf.approve.mutate(rate)}>
            Approve
          </button>
          <button
            onClick={() => {
              const note = window.prompt('Reason for rejection (sent back to the maker):')
              if (note && note.trim().length >= 5) wf.reject.mutate({ r: rate, note: note.trim() })
            }}
          >
            Reject
          </button>
        </>
      ) : null}
      {mine && can.reviewRates(ctx.roles) ? <span className="muted">(a different person must review)</span> : null}
    </div>
  )
}

function WorkflowErrors({ wf }: { wf: Workflow }) {
  return <ErrorBox error={wf.approve.error ?? wf.reject.error ?? wf.withdraw.error} />
}

const fraction = (num: number | null, den: number | null) => (num == null || den == null ? '' : `Rs ${formatCentsFractionAsRupees(num, den)}`)

// ---------------------------------------------------------------------------- job rates

const jobCol = columnsFor<JobRate>()
const emptyJob = {
  jobCode: '', placeId: '', sectionTimerGroup: 'MACHINE', description: '', basic: '1200', allowance: '',
  full: '', costMode: 'ADDITIVE' as CostMode, otNum: '3', otDen: '2', epfEligible: false, effectiveFrom: '',
}

function JobRates({ ctx }: { ctx: Ctx }) {
  const api = useApi()
  const rates = useRates<JobRate>('job', ctx)
  const wf = useWorkflow('job')
  const places = useQuery({ queryKey: ['places'], queryFn: () => api.get<Place[]>('/api/v1/places?includeInactive=true') })
  const placeName = (id: number) => places.data?.find((p) => p.id === id)?.name ?? `#${id}`
  const [form, setForm] = useState(emptyJob)
  const [editing, setEditing] = useState<JobRate | null>(null)
  const [formError, setFormError] = useState<string | null>(null)

  const columns = useMemo(
    () =>
      jobCol.columns([
        jobCol.accessor('jobCode', { header: 'Code' }),
        jobCol.accessor('placeId', { header: 'Place', cell: (c) => placeName(c.getValue()) }),
        jobCol.accessor('description', { header: 'Description', cell: (c) => c.getValue() ?? '' }),
        jobCol.accessor('sectionTimerGroup', { header: 'Section' }),
        jobCol.accessor('basicCents', { header: 'Basic', cell: (c) => formatRs(c.getValue()) }),
        jobCol.accessor('allowanceCents', { header: 'Allowance', cell: (c) => formatRs(c.getValue()) }),
        jobCol.accessor('fullDailyCents', { header: 'Full daily', cell: (c) => formatRs(c.getValue()) }),
        jobCol.accessor('costMode', { header: 'Mode' }),
        jobCol.display({ id: 'ot', header: 'OT', cell: ({ row }) => `${row.original.otMultiplierNum}/${row.original.otMultiplierDen}` }),
        jobCol.accessor('effectiveFrom', { header: 'From' }),
        jobCol.display({ id: 'status', header: 'Status', cell: ({ row }) => <StatusBadge status={row.original.review.status} /> }),
        jobCol.display({
          id: 'review',
          header: '',
          cell: ({ row }) => (
            <ReviewCell
              rate={row.original}
              ctx={ctx}
              wf={wf}
              summary={`${row.original.jobCode}: full daily ${formatRs(row.original.fullDailyCents)} from ${row.original.effectiveFrom}`}
              onEdit={() => {
                const r = row.original
                setEditing(r)
                setForm({
                  jobCode: r.jobCode, placeId: String(r.placeId), sectionTimerGroup: r.sectionTimerGroup,
                  description: r.description ?? '', basic: formatRs(r.basicCents).slice(3), allowance: formatRs(r.allowanceCents).slice(3),
                  full: formatRs(r.fullDailyCents).slice(3), costMode: r.costMode, otNum: String(r.otMultiplierNum),
                  otDen: String(r.otMultiplierDen), epfEligible: r.epfEligible, effectiveFrom: r.effectiveFrom,
                })
              }}
            />
          ),
        }),
      ]),
    [places.data, ctx.username, ctx.roles],
  )

  const basic = parseRupeesToCents(form.basic)
  const allowance = parseRupeesToCents(form.allowance)
  const expectedFull =
    basic == null || allowance == null
      ? null
      : form.costMode === 'ADDITIVE'
        ? basic + allowance
        : basic + allowance + employerStatutoryCents(basic)

  const submit = (e: FormEvent) => {
    e.preventDefault()
    const full = parseRupeesToCents(form.full)
    if (basic == null || allowance == null || full == null) {
      setFormError('Enter amounts in rupees with at most 2 decimals, e.g. 2080 or 2080.50')
      return
    }
    setFormError(null)
    wf.save.mutate(
      {
        id: editing?.id ?? null,
        body: {
          jobCode: form.jobCode, placeId: Number(form.placeId), sectionTimerGroup: form.sectionTimerGroup,
          description: form.description, basicCents: basic, allowanceCents: allowance, fullDailyCents: full,
          costMode: form.costMode, otMultiplierNum: Number(form.otNum), otMultiplierDen: Number(form.otDen),
          epfEligible: form.epfEligible, effectiveFrom: form.effectiveFrom, rowVersion: editing?.review.rowVersion ?? null,
        },
      },
      { onSuccess: () => { setForm(emptyJob); setEditing(null) } },
    )
  }

  return (
    <>
      <Section title="Job code rates">
        <ErrorBox error={rates.error} />
        <WorkflowErrors wf={wf} />
        <DataTable columns={columns} data={rates.data ?? []} rowKey={(r) => String(r.id)} empty="No rates match the filter." />
      </Section>
      {can.proposeRates(ctx.roles) ? (
        <Section title={editing ? `Revise proposal ${editing.jobCode} (v${editing.review.rowVersion})` : 'Propose a job code rate'}>
          <form className="form-grid" onSubmit={submit}>
            <Field label="Job code"><input value={form.jobCode} onChange={(e) => setForm({ ...form, jobCode: e.target.value.toUpperCase() })} required /></Field>
            <Field label="Place">
              <select value={form.placeId} onChange={(e) => setForm({ ...form, placeId: e.target.value })} required>
                <option value="">Select…</option>
                {places.data?.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
              </select>
            </Field>
            <Field label="Section timer group" hint="MACHINE, BULK, PACKING, CENTER_SHIFT, GENERAL…">
              <input value={form.sectionTimerGroup} onChange={(e) => setForm({ ...form, sectionTimerGroup: e.target.value.toUpperCase() })} required />
            </Field>
            <Field label="Description"><input value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} /></Field>
            <Field label="Cost mode">
              <select value={form.costMode} onChange={(e) => setForm({ ...form, costMode: e.target.value as CostMode })}>
                <option value="ADDITIVE">Additive</option>
                <option value="COST_INCLUSIVE">Cost-inclusive</option>
              </select>
            </Field>
            <Field label="Basic (Rs)"><input value={form.basic} onChange={(e) => setForm({ ...form, basic: e.target.value })} required /></Field>
            <Field label="Allowance (Rs)"><input value={form.allowance} onChange={(e) => setForm({ ...form, allowance: e.target.value })} required /></Field>
            <Field
              label="Full daily (Rs)"
              hint={expectedFull == null ? '' : `Must equal ${formatRs(expectedFull)} for ${form.costMode === 'ADDITIVE' ? 'basic + allowance' : 'basic + allowance + 12% + 3%'}`}
            >
              <span className="inline">
                <input value={form.full} onChange={(e) => setForm({ ...form, full: e.target.value })} required />
                {expectedFull != null ? (
                  <button type="button" onClick={() => setForm({ ...form, full: formatRs(expectedFull).slice(3).replace(/,/g, '') })}>Use</button>
                ) : null}
              </span>
            </Field>
            <Field label="OT multiplier" hint="3 / 2 = 1.5x">
              <span className="inline">
                <input className="short" value={form.otNum} onChange={(e) => setForm({ ...form, otNum: e.target.value })} /> /
                <input className="short" value={form.otDen} onChange={(e) => setForm({ ...form, otDen: e.target.value })} />
              </span>
            </Field>
            <Field label="Allowance/OT counts for EPF">
              <input type="checkbox" checked={form.epfEligible} onChange={(e) => setForm({ ...form, epfEligible: e.target.checked })} />
            </Field>
            <Field label="Effective from"><input type="date" value={form.effectiveFrom} onChange={(e) => setForm({ ...form, effectiveFrom: e.target.value })} required /></Field>
            <div className="form-actions">
              <button className="primary" disabled={wf.save.isPending}>{editing ? 'Save revision' : 'Submit for approval'}</button>
              {editing ? <button type="button" onClick={() => { setEditing(null); setForm(emptyJob) }}>Cancel</button> : null}
            </div>
            <ErrorBox error={formError ?? wf.save.error} />
          </form>
        </Section>
      ) : null}
    </>
  )
}

// ---------------------------------------------------------------------------- transport rates

const trCol = columnsFor<TransportRate>()
const PAY_STRUCTURES = ['WEIGHT_VOLUME', 'FIXED_ROUTE_DUTY', 'UNIT_LOAD', 'WAITING_TIME', 'MEAL_BATA', 'HELPER_FACTORY_FALLBACK', 'MONTHLY_FIXED']
const UNITS = ['KG', 'LITER', 'TRIP', 'DUTY_8H', 'HOUR', 'TRACTOR_LOAD', 'PALLET', 'HUSK', 'BAG', 'PIECE', 'BATA_MORNING', 'BATA_LUNCH', 'BATA_DINNER', 'BATA_AFTER_9PM', 'DAY', 'MONTH']
const emptyTransport = {
  rateCode: '', variant: '', payStructure: 'WEIGHT_VOLUME', description: '', kmMin: '', kmMax: '', material: '',
  vehicleClass: '', crewRole: '', unit: 'KG', rate: '', epfNo: '', effectiveFrom: '',
}
const blank = (s: string) => (s.trim() === '' ? null : s.trim())
const intOrNull = (s: string) => (s.trim() === '' ? null : Number.parseInt(s, 10))

function TransportRates({ ctx }: { ctx: Ctx }) {
  const rates = useRates<TransportRate>('transport', ctx)
  const wf = useWorkflow('transport')
  const [form, setForm] = useState(emptyTransport)
  const [editing, setEditing] = useState<TransportRate | null>(null)
  const [formError, setFormError] = useState<string | null>(null)

  const columns = useMemo(
    () =>
      trCol.columns([
        trCol.accessor('rateCode', { header: 'Code' }),
        trCol.accessor('variant', { header: 'Variant', cell: (c) => c.getValue() ?? '' }),
        trCol.accessor('payStructure', { header: 'Structure' }),
        trCol.display({
          id: 'band',
          header: 'KM / material / class',
          cell: ({ row: { original: r } }) =>
            [r.kmMin != null || r.kmMax != null ? `${r.kmMin ?? 0}-${r.kmMax ?? '∞'} km` : '', r.material ?? '', r.vehicleClass ?? '', r.crewRole ?? '']
              .filter(Boolean)
              .join(' · '),
        }),
        trCol.display({ id: 'rate', header: 'Rate', cell: ({ row: { original: r } }) => `${fraction(r.rateCentsNum, r.rateCentsDen)} / ${r.unit}` }),
        trCol.accessor('effectiveFrom', { header: 'From' }),
        trCol.display({ id: 'status', header: 'Status', cell: ({ row }) => <StatusBadge status={row.original.review.status} /> }),
        trCol.display({
          id: 'review',
          header: '',
          cell: ({ row }) => (
            <ReviewCell
              rate={row.original}
              ctx={ctx}
              wf={wf}
              summary={`${row.original.rateCode} ${fraction(row.original.rateCentsNum, row.original.rateCentsDen)} per ${row.original.unit}`}
              onEdit={() => {
                const r = row.original
                setEditing(r)
                setForm({
                  rateCode: r.rateCode, variant: r.variant ?? '', payStructure: r.payStructure, description: r.description ?? '',
                  kmMin: r.kmMin?.toString() ?? '', kmMax: r.kmMax?.toString() ?? '', material: r.material ?? '',
                  vehicleClass: r.vehicleClass ?? '', crewRole: r.crewRole ?? '', unit: r.unit,
                  rate: formatCentsFractionAsRupees(r.rateCentsNum, r.rateCentsDen).replace(/,/g, ''),
                  epfNo: r.epfNo ?? '', effectiveFrom: r.effectiveFrom,
                })
              }}
            />
          ),
        }),
      ]),
    [ctx.username, ctx.roles],
  )

  const submit = (e: FormEvent) => {
    e.preventDefault()
    const rate = parseRupeeRateToCentsFraction(form.rate)
    if (!rate) {
      setFormError('Enter the rate in rupees, e.g. 1.42 or 0.143')
      return
    }
    setFormError(null)
    wf.save.mutate(
      {
        id: editing?.id ?? null,
        body: {
          rateCode: form.rateCode, variant: blank(form.variant), payStructure: form.payStructure, description: blank(form.description),
          kmMin: intOrNull(form.kmMin), kmMax: intOrNull(form.kmMax), material: blank(form.material),
          vehicleClass: blank(form.vehicleClass), crewRole: blank(form.crewRole), unit: form.unit,
          rateCentsNum: rate.num, rateCentsDen: rate.den, epfNo: blank(form.epfNo), effectiveFrom: form.effectiveFrom,
          rowVersion: editing?.review.rowVersion ?? null,
        },
      },
      { onSuccess: () => { setForm(emptyTransport); setEditing(null) } },
    )
  }

  const set = (k: keyof typeof emptyTransport) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  return (
    <>
      <Section title="Transport rates">
        <ErrorBox error={rates.error} />
        <WorkflowErrors wf={wf} />
        <DataTable columns={columns} data={rates.data ?? []} rowKey={(r) => String(r.id)} empty="No rates match the filter." />
      </Section>
      {can.proposeRates(ctx.roles) ? (
        <Section title={editing ? `Revise proposal ${editing.rateCode} (v${editing.review.rowVersion})` : 'Propose a transport rate'}>
          <form className="form-grid" onSubmit={submit}>
            <Field label="Code" hint="BGT01…"><input value={form.rateCode} onChange={(e) => setForm({ ...form, rateCode: e.target.value.toUpperCase() })} required /></Field>
            <Field label="Variant"><input value={form.variant} onChange={set('variant')} /></Field>
            <Field label="Pay structure">
              <select value={form.payStructure} onChange={set('payStructure')}>{PAY_STRUCTURES.map((p) => <option key={p}>{p}</option>)}</select>
            </Field>
            <Field label="Description"><input value={form.description} onChange={set('description')} /></Field>
            <Field label="KM from"><input inputMode="numeric" value={form.kmMin} onChange={set('kmMin')} /></Field>
            <Field label="KM to" hint="Blank = no upper limit"><input inputMode="numeric" value={form.kmMax} onChange={set('kmMax')} /></Field>
            <Field label="Material">
              <select value={form.material} onChange={set('material')}><option value="">Any</option><option>DRY</option><option>WET</option></select>
            </Field>
            <Field label="Vehicle class">
              <select value={form.vehicleClass} onChange={set('vehicleClass')}>
                <option value="">Any</option><option value="LQ">LQ</option><option value="LP">LP</option><option value="LN_LJ">LN/LJ</option>
              </select>
            </Field>
            <Field label="Crew role">
              <select value={form.crewRole} onChange={set('crewRole')}>
                <option value="">Any</option><option>DRIVER</option><option>HELPER</option><option>CREW_POOL</option>
              </select>
            </Field>
            <Field label="Unit"><select value={form.unit} onChange={set('unit')}>{UNITS.map((u) => <option key={u}>{u}</option>)}</select></Field>
            <Field label="Rate (Rs per unit)" hint="Exact, e.g. 0.143"><input value={form.rate} onChange={set('rate')} required /></Field>
            <Field label="EPF No" hint="Only for employee-specific rates (BGT14)"><input value={form.epfNo} onChange={set('epfNo')} /></Field>
            <Field label="Effective from"><input type="date" value={form.effectiveFrom} onChange={set('effectiveFrom')} required /></Field>
            <div className="form-actions">
              <button className="primary" disabled={wf.save.isPending}>{editing ? 'Save revision' : 'Submit for approval'}</button>
              {editing ? <button type="button" onClick={() => { setEditing(null); setForm(emptyTransport) }}>Cancel</button> : null}
            </div>
            <ErrorBox error={formError ?? wf.save.error} />
          </form>
        </Section>
      ) : null}
    </>
  )
}

// ---------------------------------------------------------------------------- extra work rates

const exCol = columnsFor<ExtraWorkRate>()
const emptyExtra = { taskCode: '', variant: '', payType: 'TEAM_POOL' as ExtraWorkRate['payType'], description: '', amount: '', pieceUnit: '', effectiveFrom: '' }

function ExtraWorkRates({ ctx }: { ctx: Ctx }) {
  const rates = useRates<ExtraWorkRate>('extra-work', ctx)
  const wf = useWorkflow('extra-work')
  const [form, setForm] = useState(emptyExtra)
  const [editing, setEditing] = useState<ExtraWorkRate | null>(null)
  const [formError, setFormError] = useState<string | null>(null)

  const columns = useMemo(
    () =>
      exCol.columns([
        exCol.accessor('taskCode', { header: 'Code' }),
        exCol.accessor('variant', { header: 'Variant', cell: (c) => c.getValue() ?? '' }),
        exCol.accessor('description', { header: 'Description', cell: (c) => c.getValue() ?? '' }),
        exCol.accessor('payType', { header: 'Pay type' }),
        exCol.display({
          id: 'amount',
          header: 'Amount',
          cell: ({ row: { original: r } }) =>
            r.payType === 'TEAM_POOL'
              ? `${formatRs(r.poolCents)} pool`
              : `${fraction(r.rateCentsNum, r.rateCentsDen)} per ${r.payType === 'HOURLY' ? 'hour' : r.pieceUnit?.toLowerCase()}`,
        }),
        exCol.accessor('effectiveFrom', { header: 'From' }),
        exCol.display({ id: 'status', header: 'Status', cell: ({ row }) => <StatusBadge status={row.original.review.status} /> }),
        exCol.display({
          id: 'review',
          header: '',
          cell: ({ row }) => (
            <ReviewCell
              rate={row.original}
              ctx={ctx}
              wf={wf}
              summary={`${row.original.taskCode}${row.original.variant ? ` (${row.original.variant})` : ''}`}
              onEdit={() => {
                const r = row.original
                setEditing(r)
                setForm({
                  taskCode: r.taskCode, variant: r.variant ?? '', payType: r.payType, description: r.description ?? '',
                  amount:
                    r.payType === 'TEAM_POOL'
                      ? formatRs(r.poolCents).slice(3).replace(/,/g, '')
                      : formatCentsFractionAsRupees(r.rateCentsNum ?? 0, r.rateCentsDen ?? 1).replace(/,/g, ''),
                  pieceUnit: r.pieceUnit ?? '', effectiveFrom: r.effectiveFrom,
                })
              }}
            />
          ),
        }),
      ]),
    [ctx.username, ctx.roles],
  )

  const submit = (e: FormEvent) => {
    e.preventDefault()
    const base = {
      taskCode: form.taskCode, variant: blank(form.variant), payType: form.payType, description: blank(form.description),
      effectiveFrom: form.effectiveFrom, rowVersion: editing?.review.rowVersion ?? null,
    }
    let body: object
    if (form.payType === 'TEAM_POOL') {
      const pool = parseRupeesToCents(form.amount)
      if (pool == null) return setFormError('Enter the pool in rupees, e.g. 6000')
      body = { ...base, poolCents: pool }
    } else {
      const rate = parseRupeeRateToCentsFraction(form.amount)
      if (!rate) return setFormError('Enter the rate in rupees, e.g. 0.013')
      body = {
        ...base, rateCentsNum: rate.num, rateCentsDen: rate.den,
        pieceUnit: form.payType === 'PIECE_RATE' ? form.pieceUnit.toUpperCase() : null,
      }
    }
    setFormError(null)
    wf.save.mutate({ id: editing?.id ?? null, body }, { onSuccess: () => { setForm(emptyExtra); setEditing(null) } })
  }

  return (
    <>
      <Section title="Extra work rates">
        <ErrorBox error={rates.error} />
        <WorkflowErrors wf={wf} />
        <DataTable columns={columns} data={rates.data ?? []} rowKey={(r) => String(r.id)} empty="No rates match the filter." />
      </Section>
      {can.proposeRates(ctx.roles) ? (
        <Section title={editing ? `Revise proposal ${editing.taskCode} (v${editing.review.rowVersion})` : 'Propose an extra work rate'}>
          <form className="form-grid" onSubmit={submit}>
            <Field label="Code" hint="BGA01…"><input value={form.taskCode} onChange={(e) => setForm({ ...form, taskCode: e.target.value.toUpperCase() })} required /></Field>
            <Field label="Variant"><input value={form.variant} onChange={(e) => setForm({ ...form, variant: e.target.value })} /></Field>
            <Field label="Pay type">
              <select value={form.payType} onChange={(e) => setForm({ ...form, payType: e.target.value as ExtraWorkRate['payType'] })}>
                <option value="TEAM_POOL">Team pool (split equally)</option>
                <option value="PIECE_RATE">Piece rate</option>
                <option value="HOURLY">Hourly</option>
              </select>
            </Field>
            <Field label={form.payType === 'TEAM_POOL' ? 'Pool (Rs)' : form.payType === 'HOURLY' ? 'Rate per hour (Rs)' : 'Rate per piece (Rs)'}>
              <input value={form.amount} onChange={(e) => setForm({ ...form, amount: e.target.value })} required />
            </Field>
            {form.payType === 'PIECE_RATE' ? (
              <Field label="Piece unit" hint="BAG, PIECE, SIEVER, BLOWER, PERSON…">
                <input value={form.pieceUnit} onChange={(e) => setForm({ ...form, pieceUnit: e.target.value.toUpperCase() })} required />
              </Field>
            ) : null}
            <Field label="Description"><input value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} /></Field>
            <Field label="Effective from"><input type="date" value={form.effectiveFrom} onChange={(e) => setForm({ ...form, effectiveFrom: e.target.value })} required /></Field>
            <div className="form-actions">
              <button className="primary" disabled={wf.save.isPending}>{editing ? 'Save revision' : 'Submit for approval'}</button>
              {editing ? <button type="button" onClick={() => { setEditing(null); setForm(emptyExtra) }}>Cancel</button> : null}
            </div>
            <ErrorBox error={formError ?? wf.save.error} />
          </form>
        </Section>
      ) : null}
    </>
  )
}
