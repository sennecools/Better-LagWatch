import { ChevronDown, Download, Moon, RefreshCw, Sun, Upload, X } from 'lucide-react'
import { Component, useEffect, useEffectEvent, useRef, useState, type ReactNode } from 'react'
import { createRoot } from 'react-dom/client'
import './app.css'
import { hashId, listLocal, loadLocal, loadRemote, loadShared, localHref, readFile, root, start, type Summary } from './load'
import type { Report } from './report'
import Simple from './Simple'
import Technical from './Technical'

type Theme = 'dark' | 'light'

/** A report that is not on the game server: a file, a share link or a ?url= link. */
interface Opened {
  key: string
  href: string
  report: Report
}

type Screen =
  | { kind: 'loading' | 'landing' | 'empty' }
  | { kind: 'failed'; title: string; text: string; action: string; run: () => void }
  | { kind: 'report'; report: Report }

const THEME_KEY = 'lagwatch-theme'
const VIEWS = [{ label: 'Simple', View: Simple }, { label: 'Technical', View: Technical }]
const WAVE = 'M2 13h4l2.5-4 3 9 4-14 3 9H22'
const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })
const decimal = new Intl.NumberFormat(undefined, { minimumFractionDigits: 1, maximumFractionDigits: 1 })

const localKey = (id: string) => `local:${id}`
const messageOf = (error: unknown) => error instanceof Error ? error.message : String(error)
const labelOf = (time: number | string, scope: string, mspt: number) =>
  `${dateFormat.format(new Date(time))} · ${scope} · ${decimal.format(mspt)} ms`

function storedTheme(): Theme {
  try {
    return localStorage.getItem(THEME_KEY) === 'light' ? 'light' : 'dark'
  } catch {
    return 'dark'
  }
}

function applyTheme(theme: Theme) {
  document.documentElement.dataset.theme = theme
  const background = getComputedStyle(document.documentElement).getPropertyValue('--bg')
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', background)
}

function saveTheme(theme: Theme) {
  try {
    localStorage.setItem(THEME_KEY, theme)
  } catch {
    // Blocked storage only means the choice lasts for this visit.
  }
}

function Wave({ className, moving = false }: { className: string; moving?: boolean }) {
  return (
    <svg className={className} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.25"
      strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d={WAVE} pathLength={1} className={moving ? 'trace' : undefined} />
    </svg>
  )
}

function ThemeToggle() {
  const [theme, setTheme] = useState(storedTheme)
  const next = theme === 'dark' ? 'light' : 'dark'
  const label = `Use ${next} theme`
  const Icon = theme === 'dark' ? Sun : Moon
  return (
    <button type="button" className="control control-square" aria-label={label} title={label}
      onClick={() => {
        applyTheme(next)
        saveTheme(next)
        setTheme(next)
      }}>
      <Icon size={15} aria-hidden="true" />
    </button>
  )
}

function Message({ title, children, action }: { title: string; children: ReactNode; action?: ReactNode }) {
  return (
    <section className="mx-auto max-w-[520px] py-16 text-center">
      <h1 className="text-lg font-semibold text-balance">{title}</h1>
      <div className="mt-2 text-pretty break-words text-(--muted)">{children}</div>
      {action && <div className="mt-5 flex justify-center gap-2">{action}</div>}
    </section>
  )
}

const Code = ({ children }: { children: string }) =>
  <code className="font-mono text-[13px] break-all text-(--text)">{children}</code>

function Landing({ onChoose }: { onChoose: () => void }) {
  return (
    <section className="rounded-lg border border-dashed border-[color-mix(in_srgb,var(--text)_22%,transparent)] bg-(--surface) px-6 py-16 text-center">
      <Wave className="mx-auto size-10 text-(--green)" />
      <h1 className="mt-4 text-xl font-semibold tracking-tight text-balance">Open a lag report</h1>
      <p className="mx-auto mt-2 max-w-[440px] text-pretty text-(--muted)">
        Drop a report .json here to see what slows the server down. The file stays in your browser.
      </p>
      <button type="button" className="control mt-5" onClick={onChoose}>
        <Upload size={15} aria-hidden="true" />Upload report
      </button>
      <p className="mx-auto mt-8 max-w-[480px] text-[13px] text-pretty text-(--muted)">
        No report yet? Run <Code>/lagwatch scan</Code> in the game. Reports are saved in the world folder
        under <Code>data/betterlagwatch/reports</Code>.
      </p>
    </section>
  )
}

class ViewBoundary extends Component<{ children: ReactNode }, { error: unknown }> {
  state = { error: null }

  static getDerivedStateFromError(error: unknown) {
    return { error }
  }

  render() {
    if (this.state.error === null) return this.props.children
    return <Message title="Could not show this report">{messageOf(this.state.error)}</Message>
  }
}

function App() {
  const [local, setLocal] = useState<Summary[] | null>(null)
  const [opened, setOpened] = useState<Opened[]>([])
  const [selected, setSelected] = useState('')
  const [screen, setScreen] = useState<Screen>({ kind: 'loading' })
  const [busy, setBusy] = useState(true)
  const [notice, setNotice] = useState('')
  const [view, setView] = useState(0)
  const [dragging, setDragging] = useState(false)
  const pending = useRef<AbortController>(null)
  const input = useRef<HTMLInputElement>(null)

  async function run(work: (signal: AbortSignal) => Promise<void>, failed: (text: string) => void) {
    pending.current?.abort()
    const controller = pending.current = new AbortController()
    setNotice('')
    setBusy(true)
    try {
      await work(controller.signal)
    } catch (error) {
      if (!controller.signal.aborted) failed(messageOf(error))
    } finally {
      if (!controller.signal.aborted) setBusy(false)
    }
  }

  function showOpened(entry: Opened) {
    pending.current?.abort()
    setBusy(false)
    setNotice('')
    setSelected(entry.key)
    setScreen({ kind: 'report', report: entry.report })
    history.replaceState(null, '', entry.href)
  }

  function addOpened(entry: Opened) {
    setOpened(list => [entry, ...list.filter(item => item.key !== entry.key)])
    showOpened(entry)
  }

  function openLocal(id: string) {
    setSelected(localKey(id))
    history.replaceState(null, '', `${root}#${encodeURIComponent(id)}`)
    return run(async signal => {
      const report = await loadLocal(id, signal)
      signal.throwIfAborted()
      setScreen({ kind: 'report', report })
    }, text => setScreen({ kind: 'failed', title: 'Could not open this report', text, action: 'Try again', run: () => openLocal(id) }))
  }

  function openLink(title: string, load: (signal: AbortSignal) => Promise<Report>) {
    const { href } = location
    setScreen({ kind: 'loading' })
    return run(async signal => {
      const report = await load(signal)
      signal.throwIfAborted()
      addOpened({ key: href, href, report })
    }, text => setScreen({ kind: 'failed', title, text, action: 'Try again', run: () => openLink(title, load) }))
  }

  function showMissing(id: string, newest: string) {
    pending.current?.abort()
    setBusy(false)
    setSelected('')
    setScreen({
      kind: 'failed', title: 'Report not found', action: 'Open newest report', run: () => openLocal(newest),
      text: `There is no saved report "${id}". It may have been deleted. Choose another report at the top, or open the newest one.`,
    })
  }

  function refresh() {
    const hasReport = screen.kind === 'report'
    const previous = local?.[0]
    if (!hasReport) setScreen({ kind: 'loading' })
    return run(async signal => {
      const list = await listLocal(signal)
      signal.throwIfAborted()
      if (list === null) {
        setScreen({ kind: 'landing' })
        return
      }
      setLocal(list)
      const newest = list[0]
      const showsFile = hasReport && !selected.startsWith('local:')
      if (showsFile) {
        setNotice('The report list is up to date.')
      } else if (!newest) {
        history.replaceState(null, '', root)
        setSelected('')
        setScreen({ kind: 'empty' })
      } else {
        const followsNewest = previous && selected === localKey(previous.id)
        const wanted = followsNewest ? newest.id : selected.slice('local:'.length) || hashId() || newest.id
        if (!list.some(item => item.id === wanted)) showMissing(wanted, newest.id)
        else if (hasReport && selected === localKey(wanted)) setNotice('No newer reports.')
        else await openLocal(wanted)
      }
    }, text => {
      if (hasReport) setNotice(`Could not refresh. ${text}`)
      else setScreen({ kind: 'failed', title: 'Could not load the reports', text, action: 'Try again', run: refresh })
    })
  }

  async function openFile(file: File) {
    try {
      const report = await readFile(file)
      addOpened({ key: `file:${file.name}:${file.lastModified}`, href: root, report })
    } catch (error) {
      setNotice(`Could not open this file. ${messageOf(error)}`)
    }
  }

  const onStart = useEffectEvent(() => {
    const from = start()
    if (from.kind === 'shared') openLink('Could not open this shared report', signal => loadShared(from.id, signal))
    else if (from.kind === 'remote') openLink('Could not open the linked report', signal => loadRemote(from.url, signal))
    else refresh()
  })

  const onHash = useEffectEvent(() => {
    const id = hashId()
    if (!id || !local?.length || selected === localKey(id)) return
    if (local.some(item => item.id === id)) openLocal(id)
    else showMissing(id, local[0].id)
  })

  const onDrop = useEffectEvent((file: File) => openFile(file))

  useEffect(() => {
    const hash = () => onHash()
    const hasFiles = (event: DragEvent) => event.dataTransfer?.types.includes('Files') ?? false
    const over = (event: DragEvent) => {
      if (!hasFiles(event)) return
      event.preventDefault()
      setDragging(true)
    }
    const leave = (event: DragEvent) => {
      if (event.relatedTarget === null) setDragging(false)
    }
    const drop = (event: DragEvent) => {
      if (!hasFiles(event)) return
      event.preventDefault()
      setDragging(false)
      const file = event.dataTransfer?.files[0]
      if (file) onDrop(file)
    }
    window.addEventListener('hashchange', hash)
    window.addEventListener('dragover', over)
    window.addEventListener('dragleave', leave)
    window.addEventListener('drop', drop)
    onStart()
    return () => {
      window.removeEventListener('hashchange', hash)
      window.removeEventListener('dragover', over)
      window.removeEventListener('dragleave', leave)
      window.removeEventListener('drop', drop)
      pending.current?.abort()
    }
  }, [])

  const report = screen.kind === 'report' ? screen.report : null
  useEffect(() => {
    document.title = report?.server ? `${report.server} · Better LagWatch` : 'Better LagWatch'
  }, [report])

  const options = [
    ...opened.map(({ key, report: { server, time, scope, mspt } }) => ({ key, label: `${server} · ${labelOf(time, scope, mspt)}` })),
    ...(local ?? []).map(({ id, timestamp, scope, mspt }) => ({ key: localKey(id), label: labelOf(timestamp, scope, mspt) })),
  ]
  const localId = report && selected.startsWith('local:') ? selected.slice('local:'.length) : null
  const { View } = VIEWS[view]
  const chooseFile = () => input.current?.click()

  function pick(key: string) {
    const entry = opened.find(item => item.key === key)
    if (entry) showOpened(entry)
    else openLocal(key.slice('local:'.length))
  }

  return (
    <>
      <header className="border-b border-(--line)">
        <div className="mx-auto flex min-h-14 max-w-[1232px] flex-wrap items-center gap-2 px-4 py-2 sm:px-6">
          <div className="flex items-center gap-2 text-sm font-semibold tracking-tight whitespace-nowrap">
            <Wave className="size-5 text-(--green)" />Better LagWatch
          </div>

          {options.length > 0 && (
            <div className="relative order-last min-w-0 grow basis-full md:order-none md:ml-3 md:max-w-[480px] md:basis-0">
              <select aria-label="Report" value={selected} onChange={event => pick(event.target.value)}
                className="control w-full appearance-none justify-start truncate pr-8 font-mono text-xs font-normal tabular-nums">
                {!options.some(option => option.key === selected) && <option value={selected} disabled>Choose a report</option>}
                {options.map(({ key, label }) => <option key={key} value={key}>{label}</option>)}
              </select>
              <ChevronDown size={14} aria-hidden="true" className="pointer-events-none absolute top-1/2 right-2.5 -translate-y-1/2 text-(--muted)" />
            </div>
          )}

          <div className="ml-auto flex items-center gap-2">
            {localId && (
              <div className="hidden items-center gap-2 lg:flex">
                <a className="control" href={localHref(localId, 'json')} download={`${localId}.json`} aria-label="Download JSON">
                  <Download size={14} aria-hidden="true" />JSON
                </a>
                <a className="control" href={localHref(localId, 'md')} download={`${localId}.md`} aria-label="Download AI Markdown" title="Markdown for AI tools">
                  <Download size={14} aria-hidden="true" />MD
                </a>
              </div>
            )}
            {local && (
              <button type="button" className="control control-square" aria-label="Refresh reports" title="Refresh reports" disabled={busy} onClick={refresh}>
                <RefreshCw size={15} aria-hidden="true" />
              </button>
            )}
            <button type="button" className="control" onClick={chooseFile} aria-label="Upload report" title="Open a report .json">
              <Upload size={15} aria-hidden="true" /><span className="hidden sm:inline">Upload</span>
            </button>
            <ThemeToggle />
          </div>

          {report && (
            <div role="group" aria-label="View" className="order-last flex w-full rounded-md border border-(--line) bg-(--surface) p-0.5 md:order-none md:w-auto">
              {VIEWS.map(({ label }, index) => (
                <button key={label} type="button" className="segment grow" aria-pressed={index === view} onClick={() => setView(index)}>{label}</button>
              ))}
            </div>
          )}
        </div>
      </header>

      <input ref={input} type="file" accept=".json,application/json" hidden
        onChange={event => {
          const file = event.target.files?.[0]
          event.target.value = ''
          if (file) openFile(file)
        }} />

      <main className="mx-auto max-w-[1232px] px-4 pt-8 pb-16 sm:px-6" aria-busy={busy}>
        {screen.kind === 'loading' && (
          <div role="status" className="flex flex-col items-center gap-3 py-24 text-(--muted)">
            <Wave moving className="size-8 text-(--green)" />Loading report
          </div>
        )}
        {screen.kind === 'landing' && <Landing onChoose={chooseFile} />}
        {screen.kind === 'empty' && (
          <Message title="No lag reports yet" action={<button type="button" className="control" onClick={refresh}>Check again</button>}>
            Run <Code>/lagwatch scan</Code> in the game. The report appears here when the scan ends.
          </Message>
        )}
        {screen.kind === 'failed' && (
          <Message title={screen.title} action={
            <>
              <button type="button" className="control" disabled={busy} onClick={screen.run}>{screen.action}</button>
              <button type="button" className="control" onClick={chooseFile}>Upload report</button>
            </>
          }>{screen.text}</Message>
        )}
        {report && (
          <div inert={busy} className={busy ? 'opacity-50' : undefined}>
            <h1 className="sr-only">Lag report for {report.server}</h1>
            <ViewBoundary key={`${selected} ${view}`}><View report={report} /></ViewBoundary>
          </div>
        )}
      </main>

      {dragging && (
        <div className="pointer-events-none fixed inset-3 z-50 grid place-items-center rounded-lg border-2 border-dashed border-(--green) bg-[color-mix(in_srgb,var(--bg)_88%,transparent)] text-base font-semibold">
          Drop the report .json to open it
        </div>
      )}

      <div role="status" className="fixed inset-x-4 bottom-4 z-40 flex justify-center empty:hidden">
        {notice && (
          <div className="flex max-w-[560px] items-center gap-3 rounded-lg border border-(--line) bg-(--surface) py-2 pr-2 pl-4 text-[13px]">
            <span className="min-w-0 break-words">{notice}</span>
            <button type="button" className="grid size-7 flex-none place-items-center rounded-md text-(--muted) hover:text-(--text)" aria-label="Dismiss" onClick={() => setNotice('')}>
              <X size={14} aria-hidden="true" />
            </button>
          </div>
        )}
      </div>
    </>
  )
}

applyTheme(storedTheme())
createRoot(document.getElementById('root')!).render(<App />)
