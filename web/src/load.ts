import { validateReport, type Report } from './report'

export interface Summary {
  id: string
  timestamp: number
  scope: string
  mspt: number
  tps: number
}

export type Start =
  | { kind: 'shared'; id: string }
  | { kind: 'remote'; url: string }
  | { kind: 'local' }

const TIMEOUT_MS = 30_000
const UUID = /^[\da-f]{8}(-[\da-f]{4}){3}-[\da-f]{12}$/i
const shared = /^(.*\/)r\/([^/]*)\/?$/.exec(location.pathname)

/** The dashboard can be served from a sub-path behind a proxy, so every URL starts here. */
export const root = shared ? shared[1] : new URL('.', location.href).pathname

export function start(): Start {
  if (shared) return { kind: 'shared', id: shared[2] }
  const url = new URLSearchParams(location.search).get('url')
  return url === null ? { kind: 'local' } : { kind: 'remote', url }
}

export function hashId(): string {
  const text = location.hash.slice(1)
  try {
    return decodeURIComponent(text)
  } catch {
    return text
  }
}

export const localHref = (id: string, extension: 'json' | 'md') => `${root}api/report/${encodeURIComponent(id)}.${extension}`

async function request<T>(url: string, signal: AbortSignal, unreachable: string, read: (response: Response) => Promise<T>): Promise<T> {
  const timeout = AbortSignal.timeout(TIMEOUT_MS)
  try {
    const response = await fetch(url, { signal: AbortSignal.any([signal, timeout]), cache: 'no-store' })
    if (response.status === 401 || response.status === 403) throw new Error('The server refused access to this data.')
    if (response.status === 404) throw new Error('The server could not find this data. It may have been deleted.')
    if (!response.ok) throw new Error(`The server answered with an error (HTTP ${response.status}).`)
    return await read(response)
  } catch (error) {
    if (signal.aborted) throw signal.reason
    if (timeout.aborted) throw new Error('The server took too long to answer.')
    if (error instanceof TypeError) throw new Error(unreachable)
    throw error
  }
}

function parse(text: string): Report {
  let input: unknown
  try {
    input = JSON.parse(text)
  } catch {
    throw new Error('This is not valid JSON. The file may be damaged or incomplete.')
  }
  return validateReport(input)
}

const parseBody = async (response: Response) => parse(await response.text())

const isSummary = (item: Partial<Summary> | null): item is Summary =>
  typeof item?.id === 'string' && item.id !== '' && typeof item.scope === 'string'
  && Number.isFinite(item.timestamp) && Number.isFinite(item.mspt) && Number.isFinite(item.tps)

/** Newest first, or null when no game server hosts this page: the public site answers with its own HTML. */
export function listLocal(signal: AbortSignal): Promise<Summary[] | null> {
  return request(`${root}api/local-reports`, signal, 'The server could not be reached. Check that it is running.', async response => {
    if (!response.headers.get('Content-Type')?.includes('application/json')) return null
    const list: unknown = await response.json().catch(() => null)
    if (!Array.isArray(list) || !list.every(isSummary)) throw new Error('The report list has an unexpected format.')
    return list.sort((a, b) => b.timestamp - a.timestamp)
  })
}

export const loadLocal = (id: string, signal: AbortSignal) =>
  request(localHref(id, 'json'), signal, 'The server could not be reached. Check that it is running.', parseBody)

export async function loadShared(id: string, signal: AbortSignal): Promise<Report> {
  if (!UUID.test(id)) throw new Error('This share link is incomplete. Copy the whole link and try again.')
  return request(`${root}api/reports?id=${id}`, signal, 'The report service could not be reached. Check your connection.', parseBody)
}

export async function loadRemote(address: string, signal: AbortSignal): Promise<Report> {
  const url = URL.parse(address)
  if (url?.protocol !== 'https:' && url?.protocol !== 'http:') throw new Error('The url in this link is not a full http or https address.')
  return request(url.href, signal, `${url.host} could not be reached, or it does not let other sites read its files.`, parseBody)
}

export async function readFile(file: File): Promise<Report> {
  if (!/\.json$/i.test(file.name)) throw new Error(`${file.name} is not a .json file. Choose the report file that ends in .json.`)
  let text: string
  try {
    text = await file.text()
  } catch {
    throw new Error(`${file.name} could not be read. It may have been moved or deleted.`)
  }
  return parse(text)
}
