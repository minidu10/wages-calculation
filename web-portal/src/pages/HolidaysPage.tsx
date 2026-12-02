import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useApi } from '../lib/api'
import { can, type Role } from '../lib/roles'
import type { Holiday } from '../lib/types'
import { DataTable, columnsFor } from '../components/DataTable'
import { ErrorBox, Field, Section } from '../components/ui'

const col = columnsFor<Holiday>()

export function HolidaysPage({ roles }: { roles: Role[] }) {
  const api = useApi()
  const qc = useQueryClient()
  const editable = can.editMasterData(roles)
  const [year, setYear] = useState(new Date().getFullYear())
  const [form, setForm] = useState({ holidayDate: '', name: '', holidayType: 'POYA' as Holiday['holidayType'], num: '2', den: '1' })

  const holidays = useQuery({ queryKey: ['holidays', year], queryFn: () => api.get<Holiday[]>(`/api/v1/holidays?year=${year}`) })
  const create = useMutation({
    mutationFn: () =>
      api.post<Holiday>('/api/v1/holidays', {
        holidayDate: form.holidayDate, name: form.name, holidayType: form.holidayType,
        otMultiplierNum: Number.parseInt(form.num, 10), otMultiplierDen: Number.parseInt(form.den, 10),
      }),
    onSuccess: () => void qc.invalidateQueries({ queryKey: ['holidays'] }),
  })
  const remove = useMutation({
    mutationFn: (date: string) => api.del(`/api/v1/holidays/${date}`),
    onSuccess: () => void qc.invalidateQueries({ queryKey: ['holidays'] }),
  })

  const columns = useMemo(
    () =>
      col.columns([
        col.accessor('holidayDate', { header: 'Date' }),
        col.accessor('name', { header: 'Name' }),
        col.accessor('holidayType', { header: 'Type' }),
        col.display({
          id: 'ot',
          header: 'OT multiplier',
          cell: ({ row }) => `${row.original.otMultiplierNum}/${row.original.otMultiplierDen}`,
        }),
        col.display({
          id: 'actions',
          header: '',
          cell: ({ row }) =>
            editable && row.original.editable ? (
              <button onClick={() => remove.mutate(row.original.holidayDate)}>Delete</button>
            ) : (
              <span className="muted">{row.original.editable ? '' : 'locked history'}</span>
            ),
        }),
      ]),
    [editable, remove.mutate],
  )

  const submit = (e: FormEvent) => {
    e.preventDefault()
    create.mutate()
  }

  return (
    <>
      <Section
        title="Holidays"
        actions={
          <select value={year} onChange={(e) => setYear(Number(e.target.value))}>
            {[year - 1, year, year + 1].map((y) => (
              <option key={y}>{y}</option>
            ))}
          </select>
        }
      >
        <ErrorBox error={holidays.error ?? remove.error} />
        <DataTable columns={columns} data={holidays.data ?? []} empty="No holidays recorded for this year." rowKey={(h) => h.holidayDate} />
      </Section>
      {editable ? (
        <Section title="Add holiday">
          <form className="form-grid" onSubmit={submit}>
            <Field label="Date">
              <input type="date" value={form.holidayDate} onChange={(e) => setForm({ ...form, holidayDate: e.target.value })} required />
            </Field>
            <Field label="Name">
              <input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required />
            </Field>
            <Field label="Type">
              <select value={form.holidayType} onChange={(e) => setForm({ ...form, holidayType: e.target.value as Holiday['holidayType'] })}>
                <option>POYA</option>
                <option>PUBLIC</option>
                <option>MERCANTILE</option>
                <option>COMPANY</option>
              </select>
            </Field>
            <Field label="OT multiplier" hint="As a fraction, e.g. 2 / 1">
              <span className="inline">
                <input className="short" value={form.num} onChange={(e) => setForm({ ...form, num: e.target.value })} /> /
                <input className="short" value={form.den} onChange={(e) => setForm({ ...form, den: e.target.value })} />
              </span>
            </Field>
            <div className="form-actions">
              <button className="primary" disabled={create.isPending}>Add</button>
            </div>
            <ErrorBox error={create.error} />
          </form>
        </Section>
      ) : null}
    </>
  )
}
