import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useApi } from '../lib/api'
import { can, type Role } from '../lib/roles'
import type { Vehicle, VehicleClass } from '../lib/types'
import { DataTable, columnsFor } from '../components/DataTable'
import { ErrorBox, Field, Section } from '../components/ui'

const col = columnsFor<Vehicle>()
const emptyForm = { regNo: '', vehicleClass: 'LQ' as VehicleClass, modelCode: '', dryKgCap: '', wetLiterCap: '', active: true }

const toInt = (s: string) => (s.trim() === '' ? null : Number.parseInt(s, 10))

export function VehiclesPage({ roles }: { roles: Role[] }) {
  const api = useApi()
  const qc = useQueryClient()
  const editable = can.editMasterData(roles)
  const [form, setForm] = useState(emptyForm)
  const [editing, setEditing] = useState<string | null>(null)

  const vehicles = useQuery({ queryKey: ['vehicles'], queryFn: () => api.get<Vehicle[]>('/api/v1/vehicles') })
  const save = useMutation({
    mutationFn: () => {
      const body = {
        regNo: form.regNo, vehicleClass: form.vehicleClass, modelCode: form.modelCode.trim() || null,
        dryKgCap: toInt(form.dryKgCap), wetLiterCap: toInt(form.wetLiterCap), active: form.active,
      }
      return editing == null
        ? api.post<Vehicle>('/api/v1/vehicles', body)
        : api.put<Vehicle>(`/api/v1/vehicles/${encodeURIComponent(editing)}`, body)
    },
    onSuccess: () => {
      setForm(emptyForm)
      setEditing(null)
      void qc.invalidateQueries({ queryKey: ['vehicles'] })
    },
  })

  const columns = useMemo(
    () =>
      col.columns([
        col.accessor('regNo', { header: 'Reg No' }),
        col.accessor('vehicleClass', { header: 'Class', cell: (c) => (c.getValue() === 'LN_LJ' ? 'LN/LJ' : c.getValue()) }),
        col.accessor('modelCode', { header: 'Model', cell: (c) => c.getValue() ?? '—' }),
        col.accessor('dryKgCap', { header: 'Dry capacity (kg)', cell: (c) => c.getValue()?.toLocaleString() ?? '—' }),
        col.accessor('wetLiterCap', { header: 'Wet capacity (L)', cell: (c) => c.getValue()?.toLocaleString() ?? '—' }),
        col.accessor('active', { header: 'Active', cell: (c) => (c.getValue() ? 'Yes' : 'No') }),
        col.display({
          id: 'actions',
          header: '',
          cell: ({ row }) =>
            editable ? (
              <button
                onClick={() => {
                  const v = row.original
                  setEditing(v.regNo)
                  setForm({
                    regNo: v.regNo, vehicleClass: v.vehicleClass, modelCode: v.modelCode ?? '',
                    dryKgCap: v.dryKgCap?.toString() ?? '', wetLiterCap: v.wetLiterCap?.toString() ?? '', active: v.active,
                  })
                }}
              >
                Edit
              </button>
            ) : null,
        }),
      ]),
    [editable],
  )

  const submit = (e: FormEvent) => {
    e.preventDefault()
    save.mutate()
  }

  return (
    <>
      <Section title="Vehicles">
        <ErrorBox error={vehicles.error} />
        <DataTable columns={columns} data={vehicles.data ?? []} rowKey={(v) => v.regNo} />
      </Section>
      {editable ? (
        <Section title={editing == null ? 'Add vehicle' : `Edit ${editing}`}>
          <form className="form-grid" onSubmit={submit}>
            <Field label="Registration No">
              <input value={form.regNo} disabled={editing != null} onChange={(e) => setForm({ ...form, regNo: e.target.value })} required />
            </Field>
            <Field label="Class">
              <select value={form.vehicleClass} onChange={(e) => setForm({ ...form, vehicleClass: e.target.value as VehicleClass })}>
                <option value="LQ">LQ</option>
                <option value="LP">LP</option>
                <option value="LN_LJ">LN/LJ</option>
              </select>
            </Field>
            <Field label="Model code">
              <input value={form.modelCode} onChange={(e) => setForm({ ...form, modelCode: e.target.value.toUpperCase() })} />
            </Field>
            <Field label="Dry capacity (kg)">
              <input inputMode="numeric" value={form.dryKgCap} onChange={(e) => setForm({ ...form, dryKgCap: e.target.value })} />
            </Field>
            <Field label="Wet capacity (L)">
              <input inputMode="numeric" value={form.wetLiterCap} onChange={(e) => setForm({ ...form, wetLiterCap: e.target.value })} />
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
