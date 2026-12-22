import { useId, useMemo, useState } from 'react'
import type { KeyboardEvent, PointerEvent } from 'react'
import type { TimelinePoint } from './report'
import { TICK_BUDGET_MS, precise, whole } from './Sources'

const FULL_TPS = 20
const BUCKETS = 800
const PAGE_STEPS = 10

interface Lane {
  key: keyof TimelinePoint
  label: string
  format: Intl.NumberFormat
  scale: (min: number, max: number) => [number, number]
}

const padded: Lane['scale'] = (min, max) => {
  const pad = Math.max(1, (max - min) * 0.1)
  return [Math.max(0, Math.floor(min - pad)), Math.ceil(max + pad)]
}

const LANES: Lane[] = [
  { key: 'mspt', label: 'MSPT', format: precise, scale: (_, max) => [0, Math.max(1, Math.ceil(max * 1.05))] },
  { key: 'tps', label: 'TPS', format: precise, scale: (_, max) => [0, Math.max(FULL_TPS, Math.ceil(max))] },
  { key: 'entities', label: 'Entities', format: whole, scale: padded },
  { key: 'chunks', label: 'Loaded chunks', format: whole, scale: padded },
]

const xOf = (index: number, count: number) => (count > 1 ? (index / (count - 1)) * 100 : 50)

// Every bucket keeps its lowest and highest tick, so short spikes survive on long scans.
function linePath(values: number[], y: (value: number) => number): string {
  const size = Math.max(1, Math.ceil(values.length / BUCKETS))
  const points: string[] = []
  for (let start = 0; start < values.length; start += size) {
    let low = start
    let high = start
    for (let i = start + 1; i < Math.min(start + size, values.length); i++) {
      if (values[i] < values[low]) low = i
      if (values[i] > values[high]) high = i
    }
    for (const index of new Set([Math.min(low, high), Math.max(low, high)])) {
      points.push(`${xOf(index, values.length).toFixed(3)} ${y(values[index]).toFixed(3)}`)
    }
  }
  return points.length === 1 ? `M${points[0]}h0` : `M${points.join('L')}`
}

function plotLane(lane: Lane, points: TimelinePoint[]) {
  const values = points.map(point => point[lane.key])
  const min = values.reduce((a, b) => Math.min(a, b))
  const max = values.reduce((a, b) => Math.max(a, b))
  const [low, high] = lane.scale(min, max)
  const y = (value: number) => 100 - ((value - low) / (high - low)) * 100
  const budget = lane.key === 'mspt' && high >= TICK_BUDGET_MS ? y(TICK_BUDGET_MS) : null
  return { ...lane, values, low, high, y, budget, path: linePath(values, y) }
}

export default function Timeline({ points }: { points: TimelinePoint[] }) {
  const clip = useId()
  const lanes = useMemo(() => (points.length ? LANES.map(lane => plotLane(lane, points)) : []), [points])
  const slowest = useMemo(() => points.reduce((best, point, i) => (point.mspt > points[best].mspt ? i : best), 0), [points])
  const [sample, setSample] = useState(slowest)

  if (!points.length) return <p className="tl-empty">This report has no tick samples. Run a new scan to record a timeline.</p>

  const last = points.length - 1
  const select = (index: number) => setSample(Math.min(last, Math.max(0, index)))
  const x = xOf(sample, points.length)
  const position = `Tick ${whole.format(sample + 1)} of ${whole.format(points.length)}${sample === slowest ? ', the slowest' : ''}`

  const follow = (event: PointerEvent<HTMLDivElement>) => {
    const box = event.currentTarget.getBoundingClientRect()
    select(Math.round(((event.clientX - box.left) / box.width) * last))
  }

  const onKeyDown = (event: KeyboardEvent) => {
    const target: Record<string, number> = {
      ArrowLeft: sample - 1, ArrowDown: sample - 1, ArrowRight: sample + 1, ArrowUp: sample + 1,
      PageDown: sample - PAGE_STEPS, PageUp: sample + PAGE_STEPS, Home: 0, End: last,
    }
    if (!Object.hasOwn(target, event.key)) return
    event.preventDefault()
    select(target[event.key])
  }

  return (
    <>
      <div className="tl-bar">
        <span className="tl-position">{position}</span>
        <button type="button" className="t-btn" disabled={sample === slowest} onClick={() => setSample(slowest)}>Go to slowest tick</button>
      </div>
      <div
        className="tl"
        role="slider"
        tabIndex={0}
        aria-label="Tick"
        aria-valuemin={1}
        aria-valuemax={points.length}
        aria-valuenow={sample + 1}
        aria-valuetext={[position, ...lanes.map(lane => `${lane.label} ${lane.format.format(lane.values[sample])}`)].join(', ')}
        onKeyDown={onKeyDown}
      >
        {lanes.map(lane => (
          <div key={lane.key} className="tl-lane" data-lane={lane.key}>
            <div className="tl-info">
              <span className="tl-label">{lane.label}</span>
              <span className="tl-value">{lane.format.format(lane.values[sample])}</span>
            </div>
            <div className="tl-plot" onPointerMove={follow} onPointerDown={follow}>
              <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
                <path className="tl-line" d={lane.path} />
                {lane.budget !== null && (
                  <>
                    <clipPath id={clip}><rect x="-1" y="-5" width="102" height={lane.budget + 5} /></clipPath>
                    <path className="tl-line tl-over" d={lane.path} clipPath={`url(#${clip})`} />
                    <path className="tl-budget" d={`M0 ${lane.budget}H100`} />
                  </>
                )}
              </svg>
              <i className="tl-cursor" style={{ left: `${x}%` }} />
              <i className="tl-dot" style={{ left: `${x}%`, top: `${lane.y(lane.values[sample])}%` }} />
            </div>
            <div className="tl-scale" aria-hidden="true">
              <span hidden={lane.budget !== null && lane.budget <= 15}>{whole.format(lane.high)}</span>
              {lane.budget !== null && <span className="tl-limit" style={{ top: `${lane.budget}%` }}>50 ms</span>}
              <span hidden={lane.budget !== null && lane.budget >= 85}>{whole.format(lane.low)}</span>
            </div>
          </div>
        ))}
        <div className="tl-axis" aria-hidden="true">
          <span>Tick 1</span>
          {points.length > 2 && <span>{whole.format(Math.ceil(points.length / 2))}</span>}
          {points.length > 1 && <span>{whole.format(points.length)}</span>}
        </div>
      </div>
    </>
  )
}
