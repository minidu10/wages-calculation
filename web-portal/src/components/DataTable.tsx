import { createColumnHelper, tableFeatures, useTable, type ColumnDef, type RowData } from '@tanstack/react-table'

// Core-only table (sorting/filtering are done by the API). Stable module-level features (v9 rule).
export const features = tableFeatures({})
export type Columns<T extends RowData> = ColumnDef<typeof features, T, any>[]
export const columnsFor = <T extends RowData>() => createColumnHelper<typeof features, T>()

interface Props<T extends RowData> {
  columns: Columns<T>
  data: T[]
  empty?: string
  rowKey?: (row: T) => string
}

export function DataTable<T extends RowData>({ columns, data, empty = 'Nothing to show.', rowKey }: Props<T>) {
  const table = useTable({ features, columns, data, ...(rowKey ? { getRowId: rowKey } : {}) })
  return (
    <table className="grid">
      <thead>
        {table.getHeaderGroups().map((group) => (
          <tr key={group.id}>
            {group.headers.map((header) => (
              <th key={header.id}>{header.isPlaceholder ? null : <table.FlexRender header={header} />}</th>
            ))}
          </tr>
        ))}
      </thead>
      <tbody>
        {table.getRowModel().rows.length === 0 ? (
          <tr>
            <td colSpan={columns.length} className="muted">
              {empty}
            </td>
          </tr>
        ) : (
          table.getRowModel().rows.map((row) => (
            <tr key={row.id}>
              {row.getAllCells().map((cell) => (
                <td key={cell.id}>
                  <table.FlexRender cell={cell} />
                </td>
              ))}
            </tr>
          ))
        )}
      </tbody>
    </table>
  )
}
