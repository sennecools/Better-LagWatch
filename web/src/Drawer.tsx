import { Check, Copy, Search, X } from 'lucide-react'
import { useEffect, useId, useMemo, useRef, useState } from 'react'
import { formatWhole, plural } from './simpleData'
import './simple.css'

const PAGE = 40
const COPIED_MS = 1600

export interface DrawerItem {
  key: string
  title: string
  detail: string
  place: string
  value: string
  share: string
  tp: string
}

export interface DrawerContent {
  title: string
  summary: string
  why: string
  fix: string
  note: string
  word: string
  items: DrawerItem[]
}

async function copyText(text: string, layer: Element) {
  if (navigator.clipboard && window.isSecureContext) return navigator.clipboard.writeText(text)
  // Most servers expose this page over plain HTTP, where the Clipboard API is missing.
  const focused = document.activeElement
  const area = document.createElement('textarea')
  area.value = text
  area.readOnly = true
  area.className = 'sr-only'
  layer.append(area)
  area.select()
  const copied = document.execCommand('copy')
  area.remove()
  if (focused instanceof HTMLElement) focused.focus({ preventScroll: true })
  if (!copied) throw new Error('Copy was blocked')
}

export function CopyTp({ command }: { command: string }) {
  const [status, setStatus] = useState<'idle' | 'copied' | 'blocked'>('idle')
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined)
  useEffect(() => () => clearTimeout(timer.current), [])

  if (status === 'blocked') {
    return <input className="tp-manual" readOnly autoFocus value={command} aria-label="Copy was blocked. Select and copy this command."
      onFocus={event => event.currentTarget.select()} onBlur={() => setStatus('idle')} />
  }

  async function copy(button: HTMLButtonElement) {
    clearTimeout(timer.current)
    try {
      await copyText(command, button.closest('dialog') ?? document.body)
    } catch {
      setStatus('blocked')
      return
    }
    setStatus('copied')
    timer.current = setTimeout(() => setStatus('idle'), COPIED_MS)
  }

  const copied = status === 'copied'
  return (
    <button type="button" className="tool tool-copy" data-copied={copied || undefined} title={command} onClick={event => copy(event.currentTarget)}>
      {copied ? <Check aria-hidden /> : <Copy aria-hidden />}
      <span aria-live="polite">{copied ? 'Copied!' : 'Copy TP'}</span>
    </button>
  )
}

export default function Drawer({ content, onClose }: { content: DrawerContent; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  const [query, setQuery] = useState('')
  const [limit, setLimit] = useState(PAGE)
  const { title, summary, why, fix, note, word, items } = content

  useEffect(() => {
    if (!dialog.current?.open) dialog.current?.showModal()
    const { overflow } = document.documentElement.style
    document.documentElement.style.overflow = 'hidden'
    return () => { document.documentElement.style.overflow = overflow }
  }, [])

  const matching = useMemo(() => {
    const terms = query.toLowerCase().split(/\s+/).filter(Boolean)
    if (!terms.length) return items
    return items.filter(item => {
      const text = `${item.title} ${item.detail} ${item.place}`.toLowerCase()
      return terms.every(term => text.includes(term))
    })
  }, [items, query])

  return (
    <dialog ref={dialog} className="source-drawer" aria-labelledby={titleId} onClose={onClose}
      onClick={event => { if (event.target === event.currentTarget) event.currentTarget.close() }}>
      <div className="drawer-body">
        <header className="drawer-head">
          <div className="min-w-0">
            <h2 id={titleId}>{title}</h2>
            <p>{summary}</p>
          </div>
          <button type="button" className="tool tool-icon" aria-label="Close" onClick={() => dialog.current?.close()}><X aria-hidden /></button>
        </header>
        {(why || fix) && (
          <dl className="drawer-advice">
            {why && <div><dt>Why</dt><dd>{why}</dd></div>}
            {fix && <div><dt>Fix</dt><dd>{fix}</dd></div>}
          </dl>
        )}
        {items.length > 8 && (
          <label className="drawer-search">
            <Search aria-hidden />
            <input type="search" value={query} placeholder="Filter by name, team or coordinates" aria-label={`Filter these ${word}s`}
              onChange={event => { setQuery(event.target.value); setLimit(PAGE) }} />
            <span aria-live="polite">{formatWhole(matching.length)}</span>
          </label>
        )}
        <div className="drawer-scroll">
          {note && <p className="drawer-note">{note}</p>}
          <ul>
            {matching.slice(0, limit).map(item => (
              <li key={item.key} className="source">
                <div className="min-w-0">
                  <h3 title={item.title}>{item.title}</h3>
                  {item.detail && <p>{item.detail}</p>}
                  <p className="source-place">{item.place}</p>
                </div>
                <div className="source-cost">{item.value}{item.share && <span>{item.share}</span>}</div>
                {item.tp && <CopyTp command={item.tp} />}
              </li>
            ))}
          </ul>
          {!matching.length && <p className="drawer-note">{items.length ? `No ${word}s match this filter.` : 'This cause is not tied to single blocks.'}</p>}
          {matching.length > limit && (
            <button type="button" className="tool drawer-more" onClick={() => setLimit(limit + PAGE)}>
              Show {plural(Math.min(PAGE, matching.length - limit), `more ${word}`)}
            </button>
          )}
        </div>
      </div>
    </dialog>
  )
}
