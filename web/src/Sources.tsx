import { Fragment, useDeferredValue, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { ArrowDown, ArrowUp, ChevronLeft, ChevronRight, ChevronsLeft, ChevronsRight, Search, X } from 'lucide-react'
import { CopyTp } from './Drawer'
import type { ChunkTotal, Report, Source } from './report'

export const TICK_BUDGET_MS = 50
export const whole = new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 })
export const precise = new Intl.NumberFormat('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const collator = new Intl.Collator('en', { numeric: true, sensitivity: 'base' })

const PAGE = 25
const GRID_PREFIX = /^\[AE2 Grid\]\s*/
const NO_CLAIM = 'No known claim'
const ALL = 'all'
const CHUNKS = 'chunks'
const KINDS: Record<string, string> = {
  block: 'Blocks', entity: 'Entities', ae2_grid: 'ME networks', ae2_node: 'AE2 parts',
  id_part: 'Integrated Dynamics', create_block: 'Create blocks', create_entity: 'Create entities',
}

export interface Row extends Source {
  id: number
  kind: string
  chunk: string
  text: string
}

interface Chunk extends ChunkTotal {
  id: string
  owner: string
}

export interface Model {
  rows: Row[]
  byKind: Map<string, Row[]>
  chunks: Chunk[]
}

const chunkId = (dim: string, x: number, z: number) => `${dim} ${x} ${z}`
export const known = (count: number | undefined) => (count === undefined || count < 0 ? null : count)

// Reports saved before the pivot field carry the raw pivot block as the network name.
function networkName(source: Source): Pick<Source, 'name' | 'pivot'> {
  if (source.pivot !== undefined) return { name: source.name, pivot: source.pivot.replace(GRID_PREFIX, '') }
  const nodes = known(source.grid?.nodes)
  return { name: nodes === null ? 'ME Network' : `ME Network (${nodes} nodes)`, pivot: source.name.replace(GRID_PREFIX, '') }
}

export function buildModel(report: Report): Model {
  const rows: Row[] = []
  const byKind = new Map<string, Row[]>()
  const owners = new Map<string, string>()
  for (const [kind, sources] of Object.entries(report.rows_by_kind)) {
    const list = sources.map((source, index): Row => {
      const { name, pivot } = kind === 'ae2_grid' ? networkName(source) : source
      const { mod, owner, dim, x, y, z, side, target } = source
      const chunk = chunkId(dim, x >> 4, z >> 4)
      owners.set(chunk, owner)
      return {
        ...source, id: rows.length + index, kind, chunk, pivot,
        name: name.startsWith(`${mod}:`) ? name.slice(mod.length + 1) : name,
        text: [name, pivot, mod, owner, dim, x, y, z, side, target, x >> 4, z >> 4].join(' ').toLowerCase(),
      }
    })
    byKind.set(kind, list)
    for (const row of list) rows.push(row)
  }
  const chunks = report.chunks.map(chunk => {
    const id = chunkId(chunk.dim, chunk.chunk_x, chunk.chunk_z)
    return { ...chunk, id, owner: owners.get(id) ?? '', hottest: chunk.hottest.replace(GRID_PREFIX, 'ME Network ').trim() }
  })
  return { rows, byKind, chunks }
}

export function textMatcher(query: string): (row: Row) => boolean {
  const words = query.toLowerCase().split(/[\s,]+/).filter(Boolean)
  return row => words.every(word => row.text.includes(word))
}

export function SearchField({ label, value, onChange }: { label: string, value: string, onChange: (value: string) => void }) {
  return (
    <label className="t-search">
      <Search size={14} aria-hidden="true" />
      <input type="search" aria-label={label} placeholder={label} value={value} autoComplete="off" spellCheck={false} onChange={event => onChange(event.target.value)} />
    </label>
  )
}

export function Choices({ label, items, value, onChange }: {
  label: string, items: { id: string, label: string, count: number }[], value: string, onChange: (id: string) => void
}) {
  return (
    <div className="t-choices" role="group" aria-label={label}>
      {items.map(item => (
        <button key={item.id} type="button" aria-pressed={item.id === value} onClick={() => onChange(item.id)}>
          {item.label} <span>{whole.format(item.count)}</span>
        </button>
      ))}
    </div>
  )
}

export interface Column<T> {
  key: string
  label: string
  numeric?: boolean
  /** Hidden on narrow screens. */
  wide?: boolean
  compare: (a: T, b: T) => number
  /** Blank values stay last in both directions. */
  blank?: (item: T) => boolean
  cell: (item: T) => ReactNode
}

interface Measured {
  id: number | string
  us_per_tick: number
  percent: number
  tp: string
}

const byTime = (a: Measured, b: Measured) => a.us_per_tick - b.us_per_tick

function sortItems<T extends Measured>(items: T[], { blank = () => false, compare }: Column<T>, direction: number): T[] {
  return items.toSorted((a, b) => Number(blank(a)) - Number(blank(b)) || direction * compare(a, b) || byTime(b, a))
}

function Pager({ page, pages, onPage }: { page: number, pages: number, onPage: (page: number) => void }) {
  const [draft, setDraft] = useState<string | null>(null)
  if (pages < 2) return null
  const commit = () => {
    const target = Number(draft)
    if (draft && Number.isInteger(target)) onPage(Math.min(pages, Math.max(1, target)) - 1)
    setDraft(null)
  }
  return (
    <nav className="t-pager" aria-label="Pages">
      <button type="button" className="t-icon" aria-label="First page" disabled={page === 0} onClick={() => onPage(0)}><ChevronsLeft size={14} /></button>
      <button type="button" className="t-icon" aria-label="Previous page" disabled={page === 0} onClick={() => onPage(page - 1)}><ChevronLeft size={14} /></button>
      <input
        aria-label="Page"
        inputMode="numeric"
        value={draft ?? String(page + 1)}
        onChange={event => setDraft(event.target.value)}
        onBlur={commit}
        onKeyDown={event => event.key === 'Enter' && commit()}
      />
      <span>of {whole.format(pages)}</span>
      <button type="button" className="t-icon" aria-label="Next page" disabled={page === pages - 1} onClick={() => onPage(page + 1)}><ChevronRight size={14} /></button>
      <button type="button" className="t-icon" aria-label="Last page" disabled={page === pages - 1} onClick={() => onPage(pages - 1)}><ChevronsRight size={14} /></button>
    </nav>
  )
}

export function DataTable<T extends Measured>({ label, items, keep, columns, size = PAGE, detail, empty }: {
  label: string, items: T[], keep: (item: T) => boolean, columns: Column<T>[], size?: number, detail?: (item: T) => ReactNode, empty: string
}) {
  const [sort, setSort] = useState({ key: 'time', direction: -1 })
  const [paging, setPaging] = useState({ items, keep, page: 0 })
  const [open, setOpen] = useState<T['id'] | null>(null)

  const all = useMemo<Column<T>[]>(() => [...columns, {
    key: 'time', label: 'µs/tick', numeric: true, compare: byTime,
    cell: item => <>{precise.format(item.us_per_tick)}<div className="t-sub">{precise.format(item.percent)}%</div></>,
  }], [columns])
  const sorted = useMemo(() => sortItems(items, all.find(column => column.key === sort.key)!, sort.direction), [items, all, sort])
  const found = useMemo(() => sorted.filter(keep), [sorted, keep])
  const peak = useMemo(() => items.reduce((max, item) => Math.max(max, item.us_per_tick), 0), [items])

  const page = paging.items === items && paging.keep === keep ? paging.page : 0
  const start = page * size
  const goTo = (next: number) => setPaging({ items, keep, page: next })
  const pager = <Pager page={page} pages={Math.ceil(found.length / size)} onPage={goTo} />

  if (!found.length) return <p className="t-empty" role="status">{items.length ? 'Nothing matches this search. Change or clear the filters.' : empty}</p>

  return (
    <>
      <div className="t-range">
        <span role="status">{whole.format(start + 1)} to {whole.format(Math.min(start + size, found.length))} of {whole.format(found.length)}</span>
        {pager}
      </div>
      <table className="t-table" aria-label={label}>
        <thead>
          <tr>
            {all.map(column => {
              const active = sort.key === column.key
              const Arrow = sort.direction < 0 ? ArrowDown : ArrowUp
              const direction = active ? -sort.direction : column.numeric ? -1 : 1
              return (
                <th key={column.key} scope="col" data-wide={column.wide} data-numeric={column.numeric} aria-sort={active ? (sort.direction < 0 ? 'descending' : 'ascending') : undefined}>
                  <button type="button" onClick={() => { setSort({ key: column.key, direction }); goTo(0) }}>
                    {column.label}{active && <Arrow size={12} aria-hidden="true" />}
                  </button>
                </th>
              )
            })}
            <th className="t-tp"><span className="sr-only">Teleport command</span></th>
          </tr>
        </thead>
        <tbody>
          {found.slice(start, start + size).map(item => {
            const more = detail?.(item)
            const shown = Boolean(more) && open === item.id
            return (
              <Fragment key={item.id}>
                <tr data-open={shown}>
                  {all.map((column, index) => (
                    <td key={column.key} data-wide={column.wide} data-numeric={column.numeric}>
                      {index === 0 && more ? (
                        <button type="button" className="t-expand" aria-expanded={shown} onClick={() => setOpen(shown ? null : item.id)}>
                          <ChevronRight size={14} aria-hidden="true" /><span>{column.cell(item)}</span>
                        </button>
                      ) : column.cell(item)}
                      {column.key === 'time' && <i className="t-meter" style={{ width: `${peak > 0 ? (item.us_per_tick / peak) * 100 : 0}%` }} />}
                    </td>
                  ))}
                  <td className="t-tp"><CopyTp command={item.tp} /></td>
                </tr>
                {shown && <tr className="t-detail"><td colSpan={all.length + 1}>{more}</td></tr>}
              </Fragment>
            )
          })}
        </tbody>
      </table>
      <div className="t-range t-range-end">{pager}</div>
    </>
  )
}

const compareText = (read: (row: Row) => string) => (a: Row, b: Row) => collator.compare(read(a), read(b))
const position = (row: Row) => `${row.x} ${row.y} ${row.z}`

export const ownerColumn: Column<Row> = {
  key: 'owner', label: 'FTB owner', wide: true, compare: compareText(row => row.owner), blank: row => !row.owner,
  cell: row => row.owner || <span className="t-none">{NO_CLAIM}</span>,
}

export const placeColumn: Column<Row> = {
  key: 'place', label: 'Location', wide: true,
  compare: (a, b) => collator.compare(a.dim, b.dim) || a.x - b.x || a.y - b.y || a.z - b.z,
  cell: row => <><span className="t-num">{position(row)}</span><div className="t-sub">{row.dim}</div></>,
}

export const callsColumn: Column<Row> = { key: 'calls', label: 'Calls', wide: true, numeric: true, compare: (a, b) => a.calls - b.calls, cell: row => whole.format(row.calls) }

export function NameCell({ row, note }: { row: Row, note: string }) {
  return (
    <>
      <span className="t-name">{row.name}</span>
      {note && <span className="t-sub">{note}</span>}
      <span className="t-sub t-narrow">{row.mod}, {row.owner || NO_CLAIM}</span>
      <span className="t-sub t-narrow">{row.dim} {position(row)}</span>
    </>
  )
}

const facing = (row: Row) => [row.side && `${row.side} side`, row.target && `facing ${row.target}`].filter(Boolean).join(', ')

const ROW_COLUMNS: Column<Row>[] = [
  { key: 'name', label: 'Source', compare: compareText(row => row.name), cell: row => <NameCell row={row} note={row.kind === 'ae2_grid' ? row.pivot ?? '' : facing(row)} /> },
  { key: 'mod', label: 'Mod', wide: true, compare: compareText(row => row.mod), cell: row => row.mod },
  ownerColumn, placeColumn, callsColumn,
]

const CHUNK_COLUMNS: Column<Chunk>[] = [
  {
    key: 'chunk', label: 'Chunk', compare: (a, b) => a.chunk_x - b.chunk_x || a.chunk_z - b.chunk_z,
    cell: chunk => <><span className="t-name t-num">{chunk.chunk_x} {chunk.chunk_z}</span><span className="t-sub">{chunk.dim}</span><span className="t-sub t-narrow">Hottest: {chunk.hottest}</span></>,
  },
  { key: 'owner', label: 'FTB owner', wide: true, compare: (a, b) => collator.compare(a.owner, b.owner), blank: chunk => !chunk.owner, cell: chunk => chunk.owner || <span className="t-none">{NO_CLAIM}</span> },
  { key: 'hottest', label: 'Hottest source', wide: true, compare: (a, b) => collator.compare(a.hottest, b.hottest), cell: chunk => chunk.hottest },
  { key: 'sources', label: 'Sources', wide: true, numeric: true, compare: (a, b) => a.sources - b.sources, cell: chunk => whole.format(chunk.sources) },
]

export function inspectionOf({ inspection }: Row): ReactNode {
  return inspection && (
    <dl className="t-inspection">
      <div><dt>State when the scan ended</dt><dd>{inspection.why}</dd></div>
      <div><dt>What to change</dt><dd>{inspection.fix}</dd></div>
    </dl>
  )
}

const FIELDS = [
  { key: 'mod', all: 'All mods' },
  { key: 'owner', all: 'All owners' },
  { key: 'dim', all: 'All dimensions' },
] as const
type Field = (typeof FIELDS)[number]['key']
const NO_FILTERS: Record<Field, string | null> = { mod: null, owner: null, dim: null }

export default function Sources({ model }: { model: Model }) {
  const { rows, byKind, chunks } = model
  const [kind, setKind] = useState(ALL)
  const [query, setQuery] = useState('')
  const [filters, setFilters] = useState(NO_FILTERS)
  const search = useDeferredValue(query)

  const options = useMemo(() => FIELDS.map(field => ({
    ...field, values: [...new Set(rows.map(row => row[field.key]))].sort(collator.compare),
  })), [rows])

  const keep = useMemo(() => {
    const found = textMatcher(search)
    return (row: Row) => FIELDS.every(({ key }) => filters[key] === null || row[key] === filters[key]) && found(row)
  }, [search, filters])

  const { counts, total, keepChunk } = useMemo(() => {
    const perKind = new Map<string, number>()
    const hit = new Set<string>()
    let total = 0
    for (const row of rows) {
      if (!keep(row)) continue
      perKind.set(row.kind, (perKind.get(row.kind) ?? 0) + 1)
      hit.add(row.chunk)
      total++
    }
    return { counts: perKind, total, keepChunk: (chunk: Chunk) => hit.has(chunk.id) }
  }, [rows, keep])

  const kinds = [
    { id: ALL, label: 'All', count: total },
    ...[...byKind.keys()].map(id => ({ id, label: KINDS[id] ?? id, count: counts.get(id) ?? 0 })),
    { id: CHUNKS, label: 'Chunks', count: chunks.filter(keepChunk).length },
  ]
  const filtering = query !== '' || Object.values(filters).some(value => value !== null)

  return (
    <>
      <div className="t-tools">
        <SearchField label="Search name, mod, owner or coordinates" value={query} onChange={setQuery} />
        {options.map(({ key, all, values }) => (
          <select
            key={key}
            aria-label={all}
            value={filters[key] === null ? '' : `=${filters[key]}`}
            onChange={event => setFilters({ ...filters, [key]: event.target.value ? event.target.value.slice(1) : null })}
          >
            <option value="">{all}</option>
            {values.map(value => <option key={value} value={`=${value}`}>{value || NO_CLAIM}</option>)}
          </select>
        ))}
        {filtering && <button type="button" className="t-btn" onClick={() => { setQuery(''); setFilters(NO_FILTERS) }}><X size={14} aria-hidden="true" />Clear</button>}
      </div>
      <Choices label="Source type" items={kinds} value={kind} onChange={setKind} />
      {kind === CHUNKS
        ? <DataTable key={kind} label="Chunks" items={chunks} keep={keepChunk} columns={CHUNK_COLUMNS} empty="This scan measured no chunks." />
        : <DataTable key={kind} label="Sources" items={kind === ALL ? rows : byKind.get(kind)!} keep={keep} columns={ROW_COLUMNS} detail={inspectionOf} empty="This scan measured no sources." />}
      <p className="t-note">
        {kind === CHUNKS
          ? 'Filters keep every chunk with a matching source. The time always covers the whole chunk.'
          : 'Times are averages per server tick and the percentage is the share of MSPT. ME network time includes its parts, so do not add them together. Calls cover the whole scan.'}
      </p>
    </>
  )
}
