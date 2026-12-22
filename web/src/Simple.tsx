import { ChevronRight } from 'lucide-react'
import { useMemo, useState } from 'react'
import Drawer, { CopyTp, type DrawerContent, type DrawerItem } from './Drawer'
import type { ForcedTeam, Report, TimelinePoint } from './report'
import {
  buildDashboard, formatDecimal, formatMillis, formatPercent, formatWhole, FULL_TPS, healthOf, idName, modName, plural, rowName, rowWord,
  TICK_BUDGET_MS, toneOf, type Cause, type Row, type Share,
} from './simpleData'
import './simple.css'

const TRACE = { width: 288, height: 36, columns: 96, widest: 6 }
const TOP_LOADERS = 3

function TickTrace({ timeline }: { timeline: TimelinePoint[] }) {
  const [active, setActive] = useState<number | null>(null)
  // Each column keeps the worst tick of its slice, so no spike disappears in a long scan.
  const { columns, worst } = useMemo(() => {
    const ticks = timeline.map(({ mspt }, index) => ({ mspt, number: index + 1 }))
    const slowest = (slice: typeof ticks) => slice.reduce((most, tick) => (tick.mspt > most.mspt ? tick : most))
    const count = Math.min(TRACE.columns, ticks.length)
    const columns = Array.from({ length: count }, (_, index) =>
      slowest(ticks.slice(Math.floor((index * ticks.length) / count), Math.floor(((index + 1) * ticks.length) / count))))
    return { columns, worst: slowest(ticks) }
  }, [timeline])

  const step = Math.min(TRACE.widest, TRACE.width / columns.length)
  const width = step * columns.length
  const scale = TRACE.height / Math.max(worst.mspt, TICK_BUDGET_MS * 1.25)
  const budget = TRACE.height - TICK_BUDGET_MS * scale
  const shown = active === null ? undefined : columns[active]
  const over = timeline.filter(({ mspt }) => mspt > TICK_BUDGET_MS).length

  return (
    <div className="tick-trace">
      <svg viewBox={`0 0 ${width} ${TRACE.height}`} style={{ maxWidth: width }} preserveAspectRatio="none" role="img"
        aria-label={`Time per tick. ${formatWhole(over)} of ${plural(timeline.length, 'tick')} went over the ${TICK_BUDGET_MS} ms budget. The slowest took ${formatDecimal(worst.mspt)} ms.`}
        onPointerLeave={() => setActive(null)}
        onPointerMove={event => {
          const box = event.currentTarget.getBoundingClientRect()
          setActive(Math.min(columns.length - 1, Math.max(0, Math.floor(((event.clientX - box.left) / box.width) * columns.length))))
        }}>
        {columns.map(({ mspt, number }, index) => {
          const height = Math.max(1, mspt * scale)
          const within = Math.min(height, TICK_BUDGET_MS * scale)
          return (
            <g key={number} className={index === active ? 'on' : undefined}>
              <rect className="tick-within" x={index * step} y={TRACE.height - within} width={step - 1} height={within} />
              {height > within && <rect className="tick-over" x={index * step} y={TRACE.height - height} width={step - 1} height={height - within} />}
            </g>
          )
        })}
        <line x1="0" x2={width} y1={budget} y2={budget} />
      </svg>
      <dl className="metric">
        <dt>{shown ? `Tick ${formatWhole(shown.number)}` : 'Slowest tick'}</dt>
        <dd>{formatWhole((shown ?? worst).mspt)}<small>ms</small></dd>
      </dl>
    </div>
  )
}

function Health({ report }: { report: Report }) {
  const { tone, word } = healthOf(report)
  const timeline = report.timeline ?? []
  const chunks = timeline.at(-1)?.chunks
  return (
    <section className="health" data-tone={tone} aria-label="Server health">
      <p className="health-word">{word}</p>
      <dl className="metric"><dt>TPS</dt><dd>{formatDecimal(report.tps)}<small>/ {FULL_TPS}</small></dd></dl>
      <dl className="metric"><dt>Tick time</dt><dd>{formatDecimal(report.mspt)}<small>ms</small></dd></dl>
      <dl className="metric"><dt>Loaded chunks</dt><dd data-missing={chunks === undefined || undefined}>{chunks === undefined ? 'Not recorded' : formatWhole(chunks)}</dd></dl>
      {timeline.length > 0 && <TickTrace timeline={timeline} />}
    </section>
  )
}

const rowItem = (row: Row, index: number): DrawerItem => ({
  key: `${row.kind} ${index}`, title: rowName(row), detail: [modName(row.mod), row.owner].filter(Boolean).join(', '),
  place: `${row.x} ${row.y} ${row.z}, ${idName(row.dim)}`, value: formatMillis(row.us_per_tick), share: formatPercent(row.percent), tp: row.tp,
})

const loaderItem = ({ team, count, dim, x, y, z }: ForcedTeam, index: number): DrawerItem => ({
  key: `${team} ${index}`, title: team, detail: '', place: y === undefined ? `X ${x}, Z ${z}, ${idName(dim)}. Height unknown.` : `${x} ${y} ${z}, ${idName(dim)}`,
  value: formatWhole(count), share: count === 1 ? 'chunk' : 'chunks', tp: y === undefined ? '' : `/lagwatch tp ${dim} ${x} ${y} ${z}`,
})

function rowContent(title: string, percent: number | null, rows: Row[], advice: { why: string; fix: string; note: string }): DrawerContent {
  const word = rowWord(rows)
  const nested = ['ae2_grid', 'ae2_node'].every(kind => rows.some(row => row.kind === kind))
  return {
    title, word, why: advice.why, fix: advice.fix,
    summary: [percent !== null && `${formatPercent(percent)} of tick time`, rows.length > 0 && plural(rows.length, word)].filter(Boolean).join(', '),
    note: [advice.note, nested && 'Networks include the time of their parts, so do not add them up.'].filter(Boolean).join(' '),
    items: [...rows].sort((a, b) => b.us_per_tick - a.us_per_tick).map(rowItem),
  }
}

function causeContent({ name, percent, rows, exact, loaders, why, fix }: Cause): DrawerContent {
  if (loaders.length) return { title: name, summary: 'Force-loaded chunks per team', why, fix, note: '', word: 'team', items: loaders.map(loaderItem) }
  return rowContent(name, percent, rows, { why, fix, note: exact || !rows.length ? '' : 'This lists everything measured at the same spot.' })
}

function CauseRow({ cause, onInspect }: { cause: Cause; onInspect: () => void }) {
  const { name, percent, owner, loaders } = cause
  const [loader] = loaders.map(loaderItem)
  const why = loaders.length ? `Top loaders: ${loaders.slice(0, TOP_LOADERS).map(({ team, count }) => `${team} (${formatWhole(count)})`).join(', ')}` : cause.why
  const tp = cause.tp || loader?.tp
  return (
    <li className="cause" data-tone={toneOf(percent)}>
      <p className="cause-share">{percent === null ? <small>Not timed</small> : <>{formatPercent(percent)}<small>of tick</small></>}</p>
      <div className="cause-text">
        <div className="cause-title">
          <h3 title={name}>{name}</h3>
          {owner && <span className="owner" title={`Owner: ${owner}`}>{owner}</span>}
        </div>
        {why && <p title={why}>{why}</p>}
      </div>
      {cause.fix && <p className="cause-fix" title={cause.fix}><span>Fix</span>{cause.fix}</p>}
      <div className="cause-actions">
        {tp && <CopyTp command={tp} />}
        <button type="button" className="tool" aria-haspopup="dialog" aria-label={`Inspect ${name}`} onClick={onInspect}>Inspect</button>
      </div>
    </li>
  )
}

function Shares({ title, shares, largest, onOpen }: { title: string; shares: Share[]; largest: number; onOpen: (share: Share) => void }) {
  return (
    <section className="shares">
      <header><h2>{title}</h2>{shares.length > 0 && <span>ms per tick</span>}</header>
      <ul>
        {shares.map(share => (
          <li key={share.name}>
            <button type="button" data-tone={toneOf(share.percent)} aria-haspopup="dialog" onClick={() => onOpen(share)}>
              <span className="share-name" title={share.name}>{share.name}</span>
              <span className="share-track" aria-hidden><i style={{ width: `${largest > 0 ? (share.percent / largest) * 100 : 0}%` }} /></span>
              <span className="share-time">{formatMillis(share.micros)}</span>
              <span className="share-percent">{formatPercent(share.percent)}</span>
              <ChevronRight aria-hidden />
            </button>
          </li>
        ))}
      </ul>
      {!shares.length && <p className="empty">No mod used measurable time.</p>}
    </section>
  )
}

export default function Simple({ report }: { report: Report }) {
  const [drawer, setDrawer] = useState<DrawerContent | null>(null)
  const { causes, notice, teams, mods } = useMemo(() => buildDashboard(report), [report])
  // Both lists share one scale, so bars next to each other compare.
  const largest = Math.max(0, ...[...teams, ...mods].map(({ percent }) => percent))
  const openShare = ({ name, percent, rows }: Share) => setDrawer(rowContent(name, percent, rows, { why: '', fix: '', note: '' }))

  return (
    <div className="simple">
      <Health report={report} />
      <section className="causes">
        <header><h2>Fix First</h2>{notice && <p>{notice}</p>}</header>
        {causes.length > 0
          ? <ol>{causes.map((cause, index) => <CauseRow key={index} cause={cause} onInspect={() => setDrawer(causeContent(cause))} />)}</ol>
          : <p className="empty">No big lag sources found.</p>}
      </section>
      <div className="split">
        {teams.length > 0 && <Shares title="Lag by Base / Team" shares={teams} largest={largest} onOpen={openShare} />}
        <Shares title="Lag by Mod" shares={mods} largest={largest} onOpen={openShare} />
      </div>
      {drawer && <Drawer content={drawer} onClose={() => setDrawer(null)} />}
    </div>
  )
}
