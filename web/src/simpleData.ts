import type { Finding, ForcedTeam, Report, Source } from './report'

export type Tone = 'good' | 'warn' | 'bad' | 'mild'
export type Row = Source & { kind: string }

export interface Cause {
  name: string
  why: string
  fix: string
  owner: string
  tp: string
  impact: number | null
  percent: number | null
  rows: Row[]
  exact: boolean
  loaders: ForcedTeam[]
}

export interface Share {
  name: string
  micros: number
  percent: number
  rows: Row[]
}

export interface Dashboard {
  causes: Cause[]
  notice: string
  teams: Share[]
  mods: Share[]
}

export const TICK_BUDGET_MS = 50
export const FULL_TPS = 20
const TOP_CAUSES = 5
const TOP_BARS = 6
const SHORT_AUTO_TICKS = 20

const MOD_NAMES: Record<string, string> = {
  ae2: 'Applied Energistics 2', advanced_ae: 'Advanced AE', extendedae: 'ExtendedAE', appflux: 'Applied Flux', megacells: 'MEGA Cells',
  botanypots: 'Botany Pots', sfm: 'Super Factory Manager', mekanismgenerators: 'Mekanism Generators', productivebees: 'Productive Bees',
  justdirethings: 'Just Dire Things', pneumaticcraft: 'PneumaticCraft', computercraft: 'ComputerCraft', rftoolsutility: 'RFTools Utility',
  rftoolsbuilder: 'RFTools Builder', rftoolspower: 'RFTools Power', mysticalagriculture: 'Mystical Agriculture', mysticalagradditions: 'Mystical Agradditions',
  integrateddynamics: 'Integrated Dynamics', integratedtunnels: 'Integrated Tunnels', integratedcrafting: 'Integrated Crafting',
  industrialforegoing: 'Industrial Foregoing', immersiveengineering: 'Immersive Engineering', enderio: 'Ender IO', ironfurnaces: 'Iron Furnaces',
  sophisticatedstorage: 'Sophisticated Storage', sophisticatedbackpacks: 'Sophisticated Backpacks', functionalstorage: 'Functional Storage',
  storagedrawers: 'Storage Drawers', refinedstorage: 'Refined Storage', evilcraft: 'EvilCraft', laserio: 'LaserIO',
  xnet: 'XNet', bigreactors: 'Extreme Reactors', draconicevolution: 'Draconic Evolution', hostilenetworks: 'Hostile Neural Networks',
  allthetweaks: 'All The Tweaks', cookingforblockheads: 'Cooking for Blockheads', mob_grinding_utils: 'Mob Grinding Utils',
}

// Reports without short texts carry long technical fixes, so known ones map to a one-line action.
const SHORT_FIXES: [RegExp, string][] = [
  [/^(This is normal for fluid or chemical storage|Nothing is stuck here|Nothing is wrong with this pot)\./, 'Check Technical before changing anything.'],
  [/^Scan again before changing/, 'Rescan first.'],
  [/^One reboot is harmless/, 'Rescan. If it repeats, keep the whole network loaded.'],
  [/^(?:Start with the most expensive ME|Connect or remove isolated)/, 'Connect or remove tiny networks.'],
  [/^Remove idle growth accelerators/, 'Remove unused growth accelerators first.'],
  [/^(?:Fix the costly devices listed|Remove idle (?:buses|import))/, 'Remove buses and other devices you do not use.'],
  [/^(?:Take large Sophisticated|Move (?:the )?items|AE2 keeps rescanning)/i, 'Move the items to ME drives.'],
  [/^Remove unneeded (?:storage buses|level emitters)/, 'Store fewer item types and remove unused level emitters.'],
  [/^Set Report Inaccessible Items/, 'Set Report Inaccessible Items to Yes on this bus.'],
  [/^Keep the machine inputs/, 'Spread its patterns over more providers and machines.'],
  [/^Run fewer or smaller crafting/, 'Run fewer or smaller crafting jobs at once.'],
  [/^Check what it is working on/, 'Give it less work, or remove it if unused.'],
  [/^Run (?:the|its) program less often/, 'Run its program less often, with fewer labels.'],
  [/^Use fewer extracting sides/, 'Use fewer pulling sides and add filters.'],
  [/^Use fewer pots/, 'Use fewer pots with better soil.'],
  [/^Use fewer growth accelerators/, 'Use fewer growth accelerators.'],
  [/^Stop idle machines/, 'Stop unused machines and shorten belts.'],
  [/^Shorten cable/, 'Shorten cables and pipes, and remove unused machines.'],
  [/^Lock idle hoppers/, 'Lock unused hoppers with redstone and shorten hopper chains.'],
  [/^(?:Check the most expensive|Use fewer) .*(?:switch off|remove) idle/s, 'Use fewer, or switch off unused ones.'],
  [/^Cull /, 'Reduce mobs and collect dropped items.'],
  [/^Lower the view/, 'Lower view distance and remove unused chunk loaders.'],
]
const SHORT_FIX_WORDS = 14
const RESCAN = /^(Before you change anything, rescan [^.]*\.)(?: If it stays this costly: )?/
const RESCAN_AGAIN = ' If the server just started or reloaded, rescan first.'
const LEGACY_HINT = /^(.+?): (\d+) µs\/t(.*?)\. (.+)$/s
const LEGACY_PLACE = /(-?\d+ -?\d+ -?\d+) in ([\w.-]+:[\w./-]*[\w/-])/

const whole = new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 })
const decimal = new Intl.NumberFormat('en-US', { minimumFractionDigits: 1, maximumFractionDigits: 1 })
const precise = new Intl.NumberFormat('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const fine = new Intl.NumberFormat('en-US', { minimumFractionDigits: 3, maximumFractionDigits: 3 })

export const formatWhole = (value: number) => whole.format(value)
export const formatDecimal = (value: number) => decimal.format(value)
export const formatPercent = (value: number) => (value > 0 && value < 0.1 ? '<0.1%' : `${(value >= 10 ? whole : decimal).format(value)}%`)
export const plural = (count: number, word: string) => `${whole.format(count)} ${word}${count === 1 ? '' : 's'}`

export function formatMillis(micros: number) {
  const millis = micros / 1000
  if (micros > 0 && millis < 0.001) return '<0.001 ms'
  return `${(millis >= 100 ? whole : millis >= 10 ? decimal : millis >= 0.01 || micros === 0 ? precise : fine).format(millis)} ms`
}

const titleCase = (id: string) => id.split(/[_\s/.-]+/).filter(Boolean).map(word => word[0].toUpperCase() + word.slice(1)).join(' ')
export const idName = (id: string) => titleCase(id.slice(id.indexOf(':') + 1))
export const modName = (mod: string) => (Object.hasOwn(MOD_NAMES, mod) ? MOD_NAMES[mod] : titleCase(mod))
const plainText = (text: string) => text.replace(/\b[a-z0-9_.-]+:[a-z0-9_/.-]*[a-z0-9_]/g, idName)

function typeName(row: Row) {
  if (row.kind === 'ae2_grid') return 'ME Network'
  return row.name === 'minecraft:item' ? 'Dropped Item' : idName(row.name)
}

export function rowName(row: Row) {
  const nodes = row.grid?.nodes ?? -1
  return row.kind === 'ae2_grid' && nodes >= 0 ? `ME Network, ${plural(nodes, 'node')}` : typeName(row)
}

const isMob = (row: Row) => row.kind === 'entity' || row.kind === 'create_entity'

// A row merges all entities of one type at one place, so it is a spot and not one mob.
export function rowWord(rows: Row[]) {
  if (rows.length > 0 && rows.every(row => row.kind === 'ae2_grid')) return 'network'
  return rows.some(row => isMob(row) || row.kind === 'ae2_grid') ? 'spot' : 'block'
}

export function healthOf({ tps, mspt }: Report): { tone: Tone; word: string } {
  if (tps < 15) return { tone: 'bad', word: 'Heavy Lag' }
  return tps < 19.5 || mspt > TICK_BUDGET_MS ? { tone: 'warn', word: 'Lagging' } : { tone: 'good', word: 'Smooth' }
}

export function toneOf(percent: number | null): Tone {
  if (percent === null) return 'warn'
  return percent >= 10 ? 'bad' : percent >= 3 ? 'warn' : 'mild'
}

const sum = (rows: Row[]) => rows.reduce((total, row) => total + row.us_per_tick, 0)

function groupBy(rows: Row[], keyOf: (row: Row) => string) {
  const groups = new Map<string, Row[]>()
  for (const row of rows) {
    const group = groups.get(keyOf(row))
    if (group) group.push(row)
    else groups.set(keyOf(row), [row])
  }
  return groups
}

function dominantType(rows: Row[]) {
  const total = sum(rows)
  if (rows.length < 2 || total <= 0) return ''
  const [name, members] = [...groupBy(rows, typeName)].reduce((most, group) => (sum(group[1]) > sum(most[1]) ? group : most))
  const share = Math.round((sum(members) / total) * 100)
  return `${whole.format(members.length)} × ${name}: ${share}% of this cost.`
}

function splitRescan(fix: string) {
  const match = RESCAN.exec(fix)
  if (!match) return { warning: '', fix }
  const [prefix, warning] = match
  return { warning, fix: fix.slice(prefix.length).replace(RESCAN_AGAIN, '') || 'Rescan first.' }
}

function shortenFix(text: string) {
  const fix = splitRescan(text).fix.replace(/^Check the most expensive [^.]+? first\. /, '').replace(/^For the most expensive .+?: /s, '')
  if (!fix) return ''
  const known = SHORT_FIXES.find(([pattern]) => pattern.test(fix))
  if (known) return known[1]
  const [sentence] = /^.*?[.;](?=\s|$)/s.exec(fix.replace(/ \([^)]*\)/g, '')) ?? [fix]
  return sentence.split(/\s+/).length > SHORT_FIX_WORDS ? 'Open Technical for the full fix.' : plainText(sentence).replace(/;$/, '.')
}

function plainTitle(title: string) {
  const name = title.replace(/^(?:Mod|Block) total: /, '').replace(/^Costly /, '').replace(/, \d+ sources?$/, '')
    .replace(/ \(\d+ nodes?\).*$/, '').replace(/ \(cost not measured\)$/, '').replace(/ at -?\d.*$/, '')
  if (/^[a-z0-9_]+$/.test(name)) return modName(name)
  const plain = plainText(name)
  return plain.charAt(0).toUpperCase() + plain.slice(1)
}

type MeasuredFinding = Pick<Finding, 'title' | 'simpleName' | 'why' | 'fix' | 'detailFix' | 'owner' | 'tp' | 'rowIndices'>
  & { impact: number | null; percent: number | null }

function readHint(line: string, mspt: number): MeasuredFinding {
  const [, head, micros, , fix = ''] = LEGACY_HINT.exec(line) ?? []
  const [, coords, dim] = LEGACY_PLACE.exec(line) ?? []
  const impact = micros === undefined ? null : Number(micros)
  return {
    title: (head ?? line).replace(/ at -?\d.*$/, ''), why: '', fix, owner: '', tp: coords ? `/lagwatch tp ${dim} ${coords}` : '',
    impact, percent: impact !== null && mspt > 0 ? impact / (mspt * 10) : null,
  }
}

function measure(finding: Finding): MeasuredFinding {
  const unmeasured = finding.impactUs === 0 && !finding.tp
  return { ...finding, impact: unmeasured ? null : finding.impactUs, percent: unmeasured ? null : finding.percentOfTick }
}

interface Index {
  byIndex: Map<number, Row>
  byMod: Map<string, Row[]>
  byTp: Map<string, Row[]>
}

// Older reports carry no row indices, so the measured time has to identify the mod or source of a finding.
function linkRows({ rowIndices, impact, title, tp }: MeasuredFinding, { byIndex, byMod, byTp }: Index, mods: Report['mods']) {
  if (rowIndices) {
    const linked = rowIndices.flatMap(index => byIndex.get(index) ?? [])
    if (linked.length === rowIndices.length) return { rows: linked, exact: true }
  }
  const total = mods.find(mod => mod.us_per_tick === impact && title.endsWith(`, ${mod.sources} sources`))
  if (total) return { rows: byMod.get(total.mod) ?? [], exact: true }
  const here = (tp && byTp.get(tp)) || []
  const measured = (micros: number) => impact !== null && Math.abs(micros - impact) <= 0.51
  const matching = here.filter(row => measured(row.us_per_tick) || Object.values(row.grid?.services ?? {}).some(measured))
  return matching.length === 1 ? { rows: matching, exact: true } : { rows: here, exact: false }
}

function readCause(finding: MeasuredFinding, index: Index, report: Report, loaders: ForcedTeam[]): Cause {
  const linked = linkRows(finding, index, report.mods)
  const { simpleName, owner, tp, impact, percent } = finding
  const text = simpleName
    ? { name: simpleName, why: finding.why, fix: finding.fix }
    : { name: plainTitle(finding.title), why: linked.exact ? dominantType(linked.rows) : '', fix: shortenFix(finding.fix) }
  const name = text.name.replace(/^\d{4,}/, count => formatWhole(Number(count)))
  return { ...text, name, owner, tp, impact, percent, ...linked, loaders: /^\d+ loaded chunks\b/.test(finding.title) ? loaders : [] }
}

// Reports without ranked findings still have the time per mod, so the biggest mods stand in for them.
function recoverCauses(report: Report, byMod: Map<string, Row[]>, nestedKind: string): Cause[] {
  return report.mods.slice(0, TOP_CAUSES).map(({ mod, us_per_tick, percent }) => {
    const rows = byMod.get(mod) ?? []
    const [top] = teamShares(rows, nestedKind, report.mspt)
    const hottest = top?.rows.reduce((most, row) => (row.us_per_tick > most.us_per_tick ? row : most))
    return {
      name: modName(mod), why: dominantType(rows), fix: 'Run a new scan for exact advice.', owner: hottest?.owner ?? '', tp: hottest?.tp ?? '',
      impact: us_per_tick, percent, rows, exact: true, loaders: [],
    }
  })
}

const isExact = (cause: Cause) => cause.exact && cause.rows.length > 0

// A total is dropped when one finding inside it explains most of its time, because that one names the blocks to fix.
function withoutExplainedTotals(causes: Cause[]) {
  const exact = causes.filter(isExact)
  return causes.filter(total => {
    if (!isExact(total)) return true
    const inside = new Set(total.rows)
    return !exact.some(part => part.rows.length < total.rows.length && (part.impact ?? 0) > (total.impact ?? 0) / 2
      && part.rows.every(row => inside.has(row)))
  })
}

// Causes that share blocks with a costlier one only fill slots that are still empty.
function pickCauses(all: Cause[]) {
  const causes = withoutExplainedTotals(all)
  const picked = new Set<Cause>()
  const taken = new Set<Row>()
  for (const allowOverlap of [false, true]) {
    for (const cause of causes) {
      if (picked.size === TOP_CAUSES) break
      if (picked.has(cause) || (!allowOverlap && isExact(cause) && cause.rows.some(row => taken.has(row)))) continue
      picked.add(cause)
      if (isExact(cause)) cause.rows.forEach(row => taken.add(row))
    }
  }
  const top = causes.filter(cause => picked.has(cause))
  const loading = causes.find(cause => cause.loaders.length > 0)
  return loading && !picked.has(loading) ? [...top.slice(0, TOP_CAUSES - 1), loading] : top
}

// Network time already contains its parts, so only the larger of the two kinds counts, like the tracked total.
function teamShares(rows: Row[], nestedKind: string, mspt: number): Share[] {
  return [...groupBy(rows.filter(row => row.kind !== nestedKind), row => row.owner)].map(([owner, members]) => {
    const micros = sum(members)
    return { name: owner || 'No known claim', micros, percent: mspt > 0 ? micros / (mspt * 10) : 0, rows: members }
  }).sort((a, b) => b.micros - a.micros)
}

function noticeOf(report: Report, causes: Cause[], recovered: boolean) {
  if (report.scope === 'auto' && report.ticks < SHORT_AUTO_TICKS) return `Only ${plural(report.ticks, 'tick')} measured. Run a longer scan before changing anything.`
  const unsettled = report.diagnostics?.some(item => {
    const fix = typeof item === 'string' ? item : item.detailFix ?? item.fix
    return splitRescan(fix).warning || fix.includes(RESCAN_AGAIN) || fix.includes('Scan again before changing')
  })
  if (unsettled) return 'If the server just started, rescan before changing anything.'
  if (recovered) return 'Older report. Run a new scan for exact causes.'
  return causes.length && healthOf(report).tone === 'good' ? 'No rush. The server keeps up; these cost the most.' : ''
}

export function buildDashboard(report: Report): Dashboard {
  const rows = Object.entries(report.rows_by_kind).flatMap(([kind, entries]) => entries.map(entry => ({ ...entry, kind })))
  const kindTime = (kind: string) => sum(rows.filter(row => row.kind === kind))
  const nestedKind = kindTime('ae2_grid') >= kindTime('ae2_node') ? 'ae2_node' : 'ae2_grid'
  const byMod = groupBy(rows, row => row.mod)
  const index: Index = {
    byMod, byTp: groupBy(rows, row => row.tp),
    byIndex: new Map(rows.flatMap(row => (row.rowIndex === undefined ? [] : [[row.rowIndex, row] as const]))),
  }
  const loaders = [...(report.force_loaded_teams ?? [])].sort((a, b) => b.count - a.count)
  const found = (report.diagnostics ?? []).filter(item => typeof item !== 'string' || item.trim())
    .map(item => readCause(typeof item === 'string' ? readHint(item, report.mspt) : measure(item), index, report, loaders))
  const recovered = !report.diagnostics || report.diagnostics.some(item => typeof item === 'string')
  const all = recovered ? [...recoverCauses(report, byMod, nestedKind), ...found].sort((a, b) => (b.impact ?? -1) - (a.impact ?? -1)) : found
  const causes = pickCauses(all)
  const teams = teamShares(rows, nestedKind, report.mspt)
  return {
    causes, notice: noticeOf(report, causes, recovered),
    teams: rows.some(row => row.owner) ? teams.slice(0, TOP_BARS) : [],
    mods: report.mods.slice(0, TOP_BARS).map(({ mod, us_per_tick, percent }) => ({ name: modName(mod), micros: us_per_tick, percent, rows: byMod.get(mod) ?? [] })),
  }
}
