export interface Report {
  note: string
  server: string
  /** ISO 8601 instant in UTC. */
  time: string
  /** "world", "auto" or a player scope. */
  scope: string
  ticks: number
  mspt: number
  tps: number
  heap_bytes: number
  gc_ms: number
  tracked_us_per_tick: number
  /** Absent in old reports; plain text lines in slightly newer ones. */
  diagnostics?: (Finding | string)[]
  timeline?: TimelinePoint[]
  /** Only in "world" and "auto" reports with force-loaded chunks. */
  force_loaded_teams?: ForcedTeam[]
  mods: ModTotal[]
  chunks: ChunkTotal[]
  rows_by_kind: Record<string, Source[]>
}

export interface Finding {
  title: string
  /** Zero together with an empty tp means the cost was not measured. */
  impactUs: number
  percentOfTick: number
  owner: string
  location: string
  tp: string
  /** Short text, or the technical text when detailWhy is absent. */
  why: string
  /** Short text, or the technical text when detailFix is absent. */
  fix: string
  ae2: boolean
  simpleName?: string
  detailWhy?: string
  detailFix?: string
  /** Matches Source.rowIndex. */
  rowIndices?: number[]
}

export interface TimelinePoint {
  mspt: number
  tps: number
  entities: number
  chunks: number
}

export interface ForcedTeam {
  team: string
  count: number
  dim: string
  x: number
  /** Absent when no safe ground was found. */
  y?: number
  z: number
}

export interface Total {
  us_per_tick: number
  percent: number
  /** Number of sources in this total. */
  sources: number
  hottest: string
  tp: string
}

export interface ModTotal extends Total {
  mod: string
}

export interface ChunkTotal extends Total {
  dim: string
  chunk_x: number
  chunk_z: number
}

/** One measured row; its kind is the key in Report.rows_by_kind. */
export interface Source {
  rowIndex?: number
  name: string
  /** Pivot block of an ae2_grid row. */
  pivot?: string
  mod: string
  owner: string
  dim: string
  x: number
  y: number
  z: number
  side: string
  target?: string
  us_per_tick: number
  percent: number
  calls: number
  tp: string
  grid?: GridStats
  inspection?: Inspection
}

/** Counts of -1 are unknown. */
export interface GridStats {
  nodes: number
  storageBuses: number
  activeCpus: number
  /** Microseconds per tick by service name. */
  services: Record<string, number>
}

export interface Inspection {
  why: string
  fix: string
}

type Check = (value: unknown, path: string) => void
type OptionalKeys<T> = { [K in keyof T]-?: undefined extends T[K] ? K : never }[keyof T]
type Shape<T> = { [K in Exclude<keyof T, OptionalKeys<T>>]: Check } & { [K in OptionalKeys<T>]: OptionalCheck }
interface OptionalCheck {
  optional: Check
}

function fail(path: string, expected: string): never {
  throw new Error(`This report has an unexpected format: ${path} must be ${expected}.`)
}

const text: Check = (value, path) => {
  if (typeof value !== 'string') fail(path, 'text')
}

const number: Check = (value, path) => {
  if (!Number.isFinite(value)) fail(path, 'a number')
}

const integer: Check = (value, path) => {
  if (!Number.isInteger(value)) fail(path, 'a whole number')
}

const flag: Check = (value, path) => {
  if (typeof value !== 'boolean') fail(path, 'true or false')
}

const instant: Check = (value, path) => {
  if (typeof value !== 'string' || Number.isNaN(Date.parse(value))) fail(path, 'a date')
}

const optional = (check: Check): OptionalCheck => ({ optional: check })

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

const list = (item: Check): Check => (value, path) => {
  if (!Array.isArray(value)) fail(path, 'a list')
  value.forEach((entry, index) => item(entry, `${path}[${index}]`))
}

const record = (item: Check): Check => (value, path) => {
  if (!isRecord(value)) fail(path, 'an object')
  for (const [key, entry] of Object.entries(value)) item(entry, `${path}.${key}`)
}

function object<T>(shape: Shape<T>): Check {
  const fields = Object.entries<Check | OptionalCheck>(shape)
  return (value, path) => {
    if (!isRecord(value)) fail(path, 'an object')
    for (const [key, check] of fields) {
      const entry = Object.hasOwn(value, key) ? value[key] : undefined
      if (typeof check === 'function') check(entry, `${path}.${key}`)
      else if (entry !== undefined) check.optional(entry, `${path}.${key}`)
    }
  }
}

const finding = object<Finding>({
  title: text,
  impactUs: number,
  percentOfTick: number,
  owner: text,
  location: text,
  tp: text,
  why: text,
  fix: text,
  ae2: flag,
  simpleName: optional(text),
  detailWhy: optional(text),
  detailFix: optional(text),
  rowIndices: optional(list(integer)),
})

const diagnostic: Check = (value, path) => {
  if (typeof value !== 'string') finding(value, path)
}

const timelinePoint = object<TimelinePoint>({ mspt: number, tps: number, entities: integer, chunks: integer })

const forcedTeam = object<ForcedTeam>({
  team: text,
  count: integer,
  dim: text,
  x: integer,
  y: optional(integer),
  z: integer,
})

const total: Shape<Total> = { us_per_tick: number, percent: number, sources: integer, hottest: text, tp: text }

const source = object<Source>({
  rowIndex: optional(integer),
  name: text,
  pivot: optional(text),
  mod: text,
  owner: text,
  dim: text,
  x: integer,
  y: integer,
  z: integer,
  side: text,
  target: optional(text),
  us_per_tick: number,
  percent: number,
  calls: integer,
  tp: text,
  grid: optional(object<GridStats>({ nodes: integer, storageBuses: integer, activeCpus: integer, services: record(number) })),
  inspection: optional(object<Inspection>({ why: text, fix: text })),
})

const report = object<Report>({
  note: text,
  server: text,
  time: instant,
  scope: text,
  ticks: integer,
  mspt: number,
  tps: number,
  heap_bytes: integer,
  gc_ms: integer,
  tracked_us_per_tick: number,
  diagnostics: optional(list(diagnostic)),
  timeline: optional(list(timelinePoint)),
  force_loaded_teams: optional(list(forcedTeam)),
  mods: list(object<ModTotal>({ mod: text, ...total })),
  chunks: list(object<ChunkTotal>({ dim: text, chunk_x: integer, chunk_z: integer, ...total })),
  rows_by_kind: record(list(source)),
})

/** Returns the parsed JSON unchanged, or throws an error that names the first invalid field. */
export function validateReport(input: unknown): Report {
  report(input, 'report')
  return input as Report
}
