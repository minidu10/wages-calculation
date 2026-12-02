import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useApi } from '../lib/api'
import { can, type Role } from '../lib/roles'
import type { CostMode, Place, ShiftRule } from '../lib/types'
import { formatSeconds, minutesToSeconds, shiftWindow } from '../lib/time'
import { DataTable, columnsFor } from '../components/DataTable'
import { ErrorBox, Field, Section } from '../components/ui'

const placeCol = columnsFor<Place>()
const ruleCol = columnsFor<ShiftRule>()

const emptyPlace = { code: '', name: '', costMode: 'ADDITIVE' as CostMode, active: true }

export function PlacesPage({ roles }: { roles: Role[] }) {
  const api = useApi()
  const qc = useQueryClient()
  const editable = can.editMasterData(roles)
  const [form, setForm] = useState(emptyPlace)
  const [editingId, setEditingId] = useState<number | null>(null)
  const [selected, setSelected] = useState<Place | null>(null)

  const places = useQuery({ queryKey: ['places'], queryFn: () => api.get<Place[]>('/api/v1/places?includeInactive=true') })

  const save = useMutation({
    mutationFn: () =>
      editingId == null ? api.post<Place>('/api/v1/places', form) : api.put<Place>(`/api/v1/places/${editingId}`, form),
    onSuccess: () => {
      setForm(emptyPlace)
      setEditingId(null)
      void qc.invalidateQueries({ queryKey: ['places'] })
    },
  })

  const columns = useMemo(
    () =>
      placeCol.columns([
        placeCol.accessor('code', { header: 'Code' }),
        placeCol.accessor('name', { header: 'Name' }),
        placeCol.accessor('costMode', {
          header: 'Cost mode',
          cell: (c) => (c.getValue() === 'ADDITIVE' ? 'Additive (12%+3% on top)' : 'Cost-inclusive'),
        }),
        placeCol.accessor('active', { header: 'Active', cell: (c) => (c.getValue() ? 'Yes' : 'No') }),
        placeCol.display({
          id: 'actions',
          header: '',
          cell: ({ row }) => (
            <div className="row-actions">
              <button onClick={() => setSelected(row.original)}>Shift rules</button>
              {editable ? (
                <button
                  onClick={() => {
                    setEditingId(row.original.id)
                    setForm({ ...row.original })
                  }}
                >
                  Edit
                </button>
              ) : null}
            </div>
          ),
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
      <Section title="Places">
        <ErrorBox error={places.error} />
        <DataTable columns={columns} data={places.data ?? []} rowKey={(p) => String(p.id)} />
      </Section>

      {editable ? (
        <Section title={editingId == null ? 'Add place' : `Edit place ${form.code}`}>
          <form className="form-grid" onSubmit={submit}>
            <Field label="Code" hint="A-Z, 0-9, _ (cannot change later)">
              <input
                value={form.code}
                disabled={editingId != null}
                onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })}
                required
              />
            </Field>
            <Field label="Name">
              <input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required />
            </Field>
            <Field label="Cost mode">
              <select value={form.costMode} onChange={(e) => setForm({ ...form, costMode: e.target.value as CostMode })}>
                <option value="ADDITIVE">Additive</option>
                <option value="COST_INCLUSIVE">Cost-inclusive</option>
              </select>
            </Field>
            <Field label="Active">
              <input type="checkbox" checked={form.active} onChange={(e) => setForm({ ...form, active: e.target.checked })} />
            </Field>
            <div className="form-actions">
              <button className="primary" disabled={save.isPending}>
                Save
              </button>
              {editingId != null ? (
                <button
                  type="button"
                  onClick={() => {
                    setEditingId(null)
                    setForm(emptyPlace)
                  }}
                >
                  Cancel
                </button>
              ) : null}
            </div>
            <ErrorBox error={save.error} />
          </form>
        </Section>
      ) : null}

      {selected ? <ShiftRules place={selected} editable={editable} onClose={() => setSelected(null)} /> : null}
    </>
  )
}

function ShiftRules({ place, editable, onClose }: { place: Place; editable: boolean; onClose: () => void }) {
  const api = useApi()
  const qc = useQueryClient()
  const key = ['shift-rules', place.id]
  const base = `/api/v1/places/${place.id}/shift-rules`
  const rules = useQuery({ queryKey: key, queryFn: () => api.get<ShiftRule[]>(base) })
  const [form, setForm] = useState({ shiftCode: 'DAY', start: '08:00', end: '17:00', breakMin: '60', bufferMin: '30', effectiveFrom: '' })
  const [formError, setFormError] = useState<string | null>(null)

  const create = useMutation({
    mutationFn: (body: object) => api.post<ShiftRule>(base, body),
    onSuccess: () => void qc.invalidateQueries({ queryKey: key }),
  })
  const remove = useMutation({
    mutationFn: (id: number) => api.del(`${base}/${id}`),
    onSuccess: () => void qc.invalidateQueries({ queryKey: key }),
  })

  const columns = useMemo(
    () =>
      ruleCol.columns([
        ruleCol.accessor('shiftCode', { header: 'Shift' }),
        ruleCol.accessor('startSec', { header: 'Start', cell: (c) => formatSeconds(c.getValue()) }),
        ruleCol.accessor('endSec', { header: 'End', cell: (c) => formatSeconds(c.getValue()) }),
        ruleCol.accessor('unpaidBreakSec', { header: 'Unpaid break', cell: (c) => `${c.getValue() / 60} min` }),
        ruleCol.accessor('autoCutBufferSec', { header: 'Auto-cut buffer', cell: (c) => `${c.getValue() / 60} min` }),
        ruleCol.accessor('effectiveFrom', { header: 'Effective from' }),
        ruleCol.display({
          id: 'actions',
          header: '',
          cell: ({ row }) =>
            editable && row.original.editable ? (
              <button onClick={() => remove.mutate(row.original.id)}>Delete</button>
            ) : (
              <span className="muted">{row.original.editable ? '' : 'locked history'}</span>
            ),
        }),
      ]),
    [editable],
  )

  const submit = (e: FormEvent) => {
    e.preventDefault()
    const window = shiftWindow(form.start, form.end)
    const unpaidBreakSec = minutesToSeconds(form.breakMin)
    const autoCutBufferSec = minutesToSeconds(form.bufferMin)
    if (!window || unpaidBreakSec == null || autoCutBufferSec == null) {
      setFormError('Use HH:MM for times and whole minutes for break/buffer.')
      return
    }
    setFormError(null)
    create.mutate({ shiftCode: form.shiftCode, ...window, unpaidBreakSec, autoCutBufferSec, effectiveFrom: form.effectiveFrom })
  }

  return (
    <Section title={`Shift rules — ${place.name}`} actions={<button onClick={onClose}>Close</button>}>
      <ErrorBox error={rules.error ?? remove.error} />
      <DataTable columns={columns} data={rules.data ?? []} empty="No shift rules yet." rowKey={(r) => String(r.id)} />
      {editable ? (
        <form className="form-grid" onSubmit={submit}>
          <Field label="Shift code">
            <input value={form.shiftCode} onChange={(e) => setForm({ ...form, shiftCode: e.target.value.toUpperCase() })} />
          </Field>
          <Field label="Start (HH:MM)">
            <input value={form.start} onChange={(e) => setForm({ ...form, start: e.target.value })} />
          </Field>
          <Field label="End (HH:MM)" hint="Earlier than start = ends next day">
            <input value={form.end} onChange={(e) => setForm({ ...form, end: e.target.value })} />
          </Field>
          <Field label="Unpaid break (min)">
            <input value={form.breakMin} onChange={(e) => setForm({ ...form, breakMin: e.target.value })} />
          </Field>
          <Field label="Auto-cut buffer (min)" hint="Post-stop punches within this are cut">
            <input value={form.bufferMin} onChange={(e) => setForm({ ...form, bufferMin: e.target.value })} />
          </Field>
          <Field label="Effective from">
            <input type="date" value={form.effectiveFrom} onChange={(e) => setForm({ ...form, effectiveFrom: e.target.value })} required />
          </Field>
          <div className="form-actions">
            <button className="primary" disabled={create.isPending}>
              Add version
            </button>
          </div>
          <ErrorBox error={formError ?? create.error} />
        </form>
      ) : null}
    </Section>
  )
}
