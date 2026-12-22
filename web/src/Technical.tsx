import { useDeferredValue, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import type { Report } from './report'
import Sources, {
  Choices, DataTable, NameCell, SearchField, TICK_BUDGET_MS, buildModel, callsColumn, inspectionOf, known, ownerColumn, placeColumn, precise, textMatcher, whole,
} from './Sources'
import type { Column, Model, Row } from './Sources'
import Timeline from './Timeline'
import './technical.css'

const NETWORKS_PER_PAGE = 12
const GIB = 1024 ** 3
const NO_ROWS: Row[] = []

function spreadOf(report: Report) {
  const values = (report.timeline ?? []).map(point => point.mspt).sort((a, b) => a - b)
  if (!values.length) return null
  const middle = values.length >> 1
  const median = values.length % 2 ? values[middle] : (values[middle - 1] + values[middle]) / 2
  return { Min: values[0], Med: median, P95: values[Math.ceil(values.length * 0.95) - 1], Max: values[values.length - 1] }
}

function BudgetBar({ value, scale }: { value: number, scale: number }) {
  const share = (part: number) => `${(part / scale) * 100}%`
  return (
    <div className="tm-bar" aria-hidden="true">
      <i style={{ width: share(Math.min(value, TICK_BUDGET_MS)) }} />
      {value > TICK_BUDGET_MS && <i className="tm-over" style={{ left: share(TICK_BUDGET_MS), width: share(value - TICK_BUDGET_MS) }} />}
      <b style={{ left: share(TICK_BUDGET_MS) }} />
    </div>
  )
}

function Cell({ label, value, unit, children }: { label: string, value: string, unit: string, children: ReactNode }) {
  return (
    <div className="tm-cell">
      <dt>{label}</dt>
      <dd>{value} <small>{unit}</small></dd>
      {children}
    </div>
  )
}

function Telemetry({ report }: { report: Report }) {
  const spread = useMemo(() => spreadOf(report), [report])
  const scale = Math.max(TICK_BUDGET_MS, spread?.Max ?? 0)
  const average = `Average ${precise.format(report.mspt)} ms over ${whole.format(report.ticks)} ${report.ticks === 1 ? 'tick' : 'ticks'}.`
  return (
    <section aria-label="Telemetry">
      <dl className="tm" data-spread={spread !== null}>
        {spread
          ? Object.entries(spread).map(([label, value]) => (
            <Cell key={label} label={`${label} MSPT`} value={precise.format(value)} unit="ms"><BudgetBar value={value} scale={scale} /></Cell>
          ))
          : <Cell label="Average MSPT" value={precise.format(report.mspt)} unit="ms"><p>Min, median, P95 and max were not recorded.</p></Cell>}
        <Cell label="Heap" value={precise.format(report.heap_bytes / GIB)} unit="GiB"><p>In use</p></Cell>
        <Cell label="GC" value={whole.format(report.gc_ms)} unit="ms"><p>During the scan</p></Cell>
      </dl>
      {spread && <p className="t-note">{average} The mark on each bar is the {TICK_BUDGET_MS} ms budget for 20 TPS.</p>}
    </section>
  )
}

const servicesOf = (row: Row) => Object.entries(row.grid?.services ?? {}).sort((a, b) => b[1] - a[1])

function countColumn(key: 'nodes' | 'storageBuses' | 'activeCpus', label: string): Column<Row> {
  const read = (row: Row) => known(row.grid?.[key])
  return {
    key, label, wide: true, numeric: true, compare: (a, b) => (read(a) ?? 0) - (read(b) ?? 0), blank: row => read(row) === null,
    cell: row => {
      const count = read(row)
      return count === null ? <span className="t-none">Unknown</span> : whole.format(count)
    },
  }
}

const NETWORK_COLUMNS: Column<Row>[] = [
  { key: 'name', label: 'Network', compare: (a, b) => a.name.localeCompare(b.name, 'en', { numeric: true }), cell: row => <NameCell row={row} note={row.pivot ?? ''} /> },
  ownerColumn, placeColumn, countColumn('nodes', 'Nodes'), countColumn('storageBuses', 'Storage buses'), countColumn('activeCpus', 'Active CPUs'),
]

const PART_COLUMNS: Column<Row>[] = [
  { key: 'name', label: 'Part', compare: (a, b) => a.name.localeCompare(b.name, 'en'), cell: row => <NameCell row={row} note={row.side && `${row.side} side`} /> },
  {
    key: 'target', label: 'Facing', compare: (a, b) => (a.target ?? '').localeCompare(b.target ?? '', 'en'), blank: row => !row.target,
    cell: row => row.target ?? <span className="t-none">{row.side ? 'Unknown' : 'No side'}</span>,
  },
  ownerColumn, placeColumn, callsColumn,
]

function services(row: Row): ReactNode {
  if (!row.grid) return <p>This report has no details for this network.</p>
  const entries = servicesOf(row)
  if (!entries.length) return <p>No service timings were recorded for this network.</p>
  const peak = entries[0][1]
  return (
    <ul className="t-services" aria-label="Time per service">
      {entries.map(([name, micros]) => (
        <li key={name}>
          <span>{name}</span>
          <div><i style={{ width: `${peak > 0 ? (micros / peak) * 100 : 0}%` }} /></div>
          <span className="t-num">{precise.format(micros)} µs</span>
        </li>
      ))}
    </ul>
  )
}

function Ae2({ model }: { model: Model }) {
  const networks = model.byKind.get('ae2_grid') ?? NO_ROWS
  const parts = model.byKind.get('ae2_node') ?? NO_ROWS
  const [view, setView] = useState('networks')
  const [query, setQuery] = useState('')
  const search = useDeferredValue(query)
  const keep = useMemo(() => textMatcher(search), [search])
  const views = [{ id: 'networks', label: 'Networks', count: networks.length }, { id: 'parts', label: 'Parts', count: parts.length }]
  return (
    <>
      <div className="t-tools">
        <Choices label="AE2 view" items={views} value={view} onChange={setView} />
        <SearchField label={view === 'networks' ? 'Search networks' : 'Search parts'} value={query} onChange={setQuery} />
      </div>
      {view === 'networks'
        ? <DataTable key={view} label="ME networks" items={networks} keep={keep} columns={NETWORK_COLUMNS} size={NETWORKS_PER_PAGE} detail={services} empty="This scan measured no ME networks." />
        : <DataTable key={view} label="AE2 parts" items={parts} keep={keep} columns={PART_COLUMNS} detail={inspectionOf} empty="This scan measured no AE2 parts." />}
    </>
  )
}

export default function Technical({ report }: { report: Report }) {
  const model = useMemo(() => buildModel(report), [report])
  const scan = `${report.time} ${report.scope}`
  return (
    <div className="technical">
      <Telemetry report={report} />
      <section aria-labelledby="technical-timeline">
        <h2 id="technical-timeline">Timeline</h2>
        <Timeline key={scan} points={report.timeline ?? []} />
      </section>
      <section aria-labelledby="technical-ae2">
        <h2 id="technical-ae2">AE2</h2>
        <Ae2 key={scan} model={model} />
      </section>
      <section aria-labelledby="technical-sources">
        <h2 id="technical-sources">Sources</h2>
        <p className="t-lead">{precise.format(report.tracked_us_per_tick / 1000)} ms of the {precise.format(report.mspt)} ms tick was traced to a source.</p>
        <Sources key={scan} model={model} />
      </section>
    </div>
  )
}
