import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useApi } from '../lib/api'
import { can, type Role } from '../lib/roles'
import type { Employee, Page, PayCycle, Place } from '../lib/types'
import { DataTable, columnsFor } from '../components/DataTable'
import { ErrorBox, Field, Section } from '../components/ui'

const col = columnsFor<Employee>()

interface FormState {
  epfNo: string
  fullName: string
  homePlaceId: string
  payCycle: PayCycle
  designation: string
  nic: string
  bankAccount: string
  bankCode: string
  bankBranchCode: string
  active: boolean
}

const emptyForm: FormState = {
  epfNo: '', fullName: '', homePlaceId: '', payCycle: 'WEEKLY', designation: '',
  nic: '', bankAccount: '', bankCode: '', bankBranchCode: '', active: true,
}

interface Revealed {
  epfNo: string
  nic: string | null
  bankAccount: string | null
}

export function EmployeesPage({ roles }: { roles: Role[] }) {
  const api = useApi()
  const qc = useQueryClient()
  const editable = can.editEmployees(roles)
  const [q, setQ] = useState('')
  const [placeId, setPlaceId] = useState('')
  const [page, setPage] = useState(0)
  const [form, setForm] = useState<FormState>(emptyForm)
  const [editing, setEditing] = useState<string | null>(null)
  const [revealed, setRevealed] = useState<Revealed | null>(null)

  const places = useQuery({ queryKey: ['places'], queryFn: () => api.get<Place[]>('/api/v1/places?includeInactive=true') })
  const placeName = (id: number) => places.data?.find((p) => p.id === id)?.name ?? `#${id}`

  const params = new URLSearchParams({ page: String(page), size: '50' })
  if (q.trim()) params.set('q', q.trim())
  if (placeId) params.set('placeId', placeId)
  const employees = useQuery({
    queryKey: ['employees', params.toString()],
    queryFn: () => api.get<Page<Employee>>(`/api/v1/employees?${params}`),
  })

  const save = useMutation({
    mutationFn: () => {
      const body = {
        ...form,
        homePlaceId: Number(form.homePlaceId),
        // blank PII on edit = keep the stored value; on create = none
        nic: editing != null && form.nic === '' ? null : form.nic,
        bankAccount: editing != null && form.bankAccount === '' ? null : form.bankAccount,
      }
      return editing == null
        ? api.post<Employee>('/api/v1/employees', body)
        : api.put<Employee>(`/api/v1/employees/${encodeURIComponent(editing)}`, body)
    },
    onSuccess: () => {
      setForm(emptyForm)
      setEditing(null)
      void qc.invalidateQueries({ queryKey: ['employees'] })
    },
  })

  const reveal = useMutation({
    mutationFn: ({ epfNo, reason }: { epfNo: string; reason: string }) =>
      api.post<Revealed>(`/api/v1/employees/${encodeURIComponent(epfNo)}/sensitive`, { reason }),
    onSuccess: (data) => setRevealed(data),
  })

  const columns = useMemo(
    () =>
      col.columns([
        col.accessor('epfNo', { header: 'EPF No' }),
        col.accessor('fullName', { header: 'Name' }),
        col.accessor('homePlaceId', { header: 'Home place', cell: (c) => placeName(c.getValue()) }),
        col.accessor('payCycle', { header: 'Pay cycle' }),
        col.accessor('nicMasked', { header: 'NIC', cell: (c) => c.getValue() ?? '—' }),
        col.accessor('bankAccountMasked', { header: 'Bank account', cell: (c) => c.getValue() ?? '—' }),
        col.accessor('active', { header: 'Active', cell: (c) => (c.getValue() ? 'Yes' : 'No') }),
        col.display({
          id: 'actions',
          header: '',
          cell: ({ row }) =>
            editable ? (
              <div className="row-actions">
                <button
                  onClick={() => {
                    const e = row.original
                    setEditing(e.epfNo)
                    setForm({
                      ...emptyForm,
                      epfNo: e.epfNo, fullName: e.fullName, homePlaceId: String(e.homePlaceId), payCycle: e.payCycle,
                      designation: e.designation ?? '', bankCode: e.bankCode ?? '', bankBranchCode: e.bankBranchCode ?? '',
                      active: e.active,
                    })
                  }}
                >
                  Edit
                </button>
                <button
                  onClick={() => {
                    const reason = window.prompt('Reason for viewing full NIC / bank details (recorded in the audit log):')
                    if (reason && reason.trim().length >= 5) reveal.mutate({ epfNo: row.original.epfNo, reason: reason.trim() })
                  }}
                >
                  Reveal
                </button>
              </div>
            ) : null,
        }),
      ]),
    [editable, places.data],
  )

  const submit = (e: FormEvent) => {
    e.preventDefault()
    save.mutate()
  }

  const total = employees.data?.total ?? 0
  return (
    <>
      <Section
        title="Employees"
        actions={
          <>
            <input placeholder="Search name or EPF No" value={q} onChange={(e) => { setQ(e.target.value); setPage(0) }} />
            <select value={placeId} onChange={(e) => { setPlaceId(e.target.value); setPage(0) }}>
              <option value="">All places</option>
              {places.data?.map((p) => (
                <option key={p.id} value={p.id}>{p.name}</option>
              ))}
            </select>
          </>
        }
      >
        <ErrorBox error={employees.error ?? reveal.error} />
        {revealed ? (
          <div className="notice">
            <strong>{revealed.epfNo}</strong> NIC: {revealed.nic ?? '—'} · Bank account: {revealed.bankAccount ?? '—'}{' '}
            <button className="link" onClick={() => setRevealed(null)}>Hide</button>
          </div>
        ) : null}
        <DataTable columns={columns} data={employees.data?.items ?? []} rowKey={(e) => e.epfNo} />
        <div className="pager">
          <button disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
          <span className="muted">{total} employees · page {page + 1}</span>
          <button disabled={(page + 1) * 50 >= total} onClick={() => setPage(page + 1)}>Next</button>
        </div>
      </Section>

      {editable ? (
        <Section title={editing == null ? 'Add employee' : `Edit ${editing}`}>
          <form className="form-grid" onSubmit={submit}>
            <Field label="EPF No">
              <input value={form.epfNo} disabled={editing != null} onChange={(e) => setForm({ ...form, epfNo: e.target.value })} required />
            </Field>
            <Field label="Full name">
              <input value={form.fullName} onChange={(e) => setForm({ ...form, fullName: e.target.value })} required />
            </Field>
            <Field label="Home place">
              <select value={form.homePlaceId} onChange={(e) => setForm({ ...form, homePlaceId: e.target.value })} required>
                <option value="">Select…</option>
                {places.data?.map((p) => (
                  <option key={p.id} value={p.id}>{p.name}</option>
                ))}
              </select>
            </Field>
            <Field label="Pay cycle">
              <select value={form.payCycle} onChange={(e) => setForm({ ...form, payCycle: e.target.value as PayCycle })}>
                <option>DAILY</option>
                <option>WEEKLY</option>
                <option>MONTHLY</option>
              </select>
            </Field>
            <Field label="Designation">
              <input value={form.designation} onChange={(e) => setForm({ ...form, designation: e.target.value })} />
            </Field>
            <Field label="NIC" hint={editing != null ? 'Leave blank to keep the stored NIC' : '9 digits + V/X, or 12 digits'}>
              <input value={form.nic} autoComplete="off" onChange={(e) => setForm({ ...form, nic: e.target.value })} />
            </Field>
            <Field label="Bank account" hint={editing != null ? 'Leave blank to keep the stored account' : 'Digits only'}>
              <input value={form.bankAccount} autoComplete="off" onChange={(e) => setForm({ ...form, bankAccount: e.target.value })} />
            </Field>
            <Field label="Bank code" hint="4 digits">
              <input value={form.bankCode} onChange={(e) => setForm({ ...form, bankCode: e.target.value })} />
            </Field>
            <Field label="Branch code" hint="3 digits">
              <input value={form.bankBranchCode} onChange={(e) => setForm({ ...form, bankBranchCode: e.target.value })} />
            </Field>
            <Field label="Active">
              <input type="checkbox" checked={form.active} onChange={(e) => setForm({ ...form, active: e.target.checked })} />
            </Field>
            <div className="form-actions">
              <button className="primary" disabled={save.isPending}>Save</button>
              {editing != null ? (
                <button type="button" onClick={() => { setEditing(null); setForm(emptyForm) }}>Cancel</button>
              ) : null}
            </div>
            <ErrorBox error={save.error} />
          </form>
        </Section>
      ) : null}
    </>
  )
}
