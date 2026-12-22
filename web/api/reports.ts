import { createHash, randomUUID, timingSafeEqual } from 'node:crypto'
import { promisify } from 'node:util'
import { gunzip } from 'node:zlib'
import { get, put } from '@vercel/blob'

const MAX_UPLOAD_BYTES = 4 * 1024 * 1024
const MAX_REPORT_BYTES = 32 * 1024 * 1024
const REPORT_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
const REQUIRED_NUMBERS = ['ticks', 'mspt', 'tps'] as const
const REQUIRED_ARRAYS = ['mods', 'chunks'] as const
// Reports from mod versions before these sections existed must stay shareable.
const OPTIONAL_ARRAYS = ['diagnostics', 'timeline', 'force_loaded_teams'] as const

const gunzipAsync = promisify(gunzip)

class HttpError extends Error {
  readonly status: number
  readonly headers: Record<string, string>

  constructor(status: number, message: string, headers: Record<string, string> = {}) {
    super(message)
    this.status = status
    this.headers = headers
  }
}

export function POST(request: Request): Promise<Response> {
  return respond(async () => {
    authorize(request)
    requireStorage()
    const type = request.headers.get('content-type')?.split(';', 1)[0].trim().toLowerCase()
    if (type !== 'application/octet-stream') {
      throw new HttpError(415, 'Send the gzipped report as application/octet-stream')
    }
    const compressed = await readBody(request)
    validateReport(await decompress(compressed))
    const id = randomUUID()
    await put(blobPath(id), compressed, { access: 'private', contentType: 'application/gzip' })
    return json({ id }, 201)
  })
}

export function GET(request: Request): Promise<Response> {
  return respond(async () => {
    const id = new URL(request.url).searchParams.get('id')
    if (id === null || !REPORT_ID.test(id)) {
      throw new HttpError(400, 'Pass a valid report id')
    }
    requireStorage()
    const result = await get(blobPath(id), { access: 'private' })
    if (result?.statusCode !== 200) {
      throw new HttpError(404, 'Report not found')
    }
    // Streaming is required: decoded reports exceed the 4.5 MB limit on buffered responses.
    const gunzipStream = new DecompressionStream('gzip') as ReadableWritablePair<Uint8Array<ArrayBuffer>, Uint8Array>
    return new Response(result.stream.pipeThrough(gunzipStream), {
      headers: {
        'Content-Type': 'application/json; charset=utf-8',
        'Cache-Control': 'private, max-age=300',
        'X-Content-Type-Options': 'nosniff',
      },
    })
  })
}

async function respond(handle: () => Promise<Response>): Promise<Response> {
  try {
    return await handle()
  } catch (error) {
    if (error instanceof HttpError) {
      return json({ error: error.message }, error.status, error.headers)
    }
    console.error('Report request failed', error)
    return json({ error: 'Report storage request failed' }, 502)
  }
}

function json(body: unknown, status: number, headers: Record<string, string> = {}): Response {
  return Response.json(body, {
    status,
    headers: { 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', ...headers },
  })
}

function blobPath(id: string): string {
  return `reports/${id}.json.gz`
}

function authorize(request: Request): void {
  const token = process.env.UPLOAD_TOKEN
  if (!token) {
    return
  }
  const supplied = /^Bearer (.+)$/i.exec(request.headers.get('authorization') ?? '')?.[1] ?? ''
  if (!timingSafeEqual(sha256(supplied), sha256(token))) {
    throw new HttpError(401, 'Invalid upload token', { 'WWW-Authenticate': 'Bearer' })
  }
}

function sha256(value: string): Buffer {
  return createHash('sha256').update(value).digest()
}

function requireStorage(): void {
  if (!process.env.BLOB_READ_WRITE_TOKEN && !process.env.BLOB_STORE_ID) {
    throw new HttpError(503, 'Report storage is not configured')
  }
}

async function readBody(request: Request): Promise<Buffer> {
  if (Number(request.headers.get('content-length')) > MAX_UPLOAD_BYTES) {
    throw uploadTooLarge()
  }
  if (!request.body) {
    throw new HttpError(400, 'The request body is empty')
  }
  const chunks: Uint8Array[] = []
  let size = 0
  for await (const chunk of request.body) {
    size += chunk.byteLength
    if (size > MAX_UPLOAD_BYTES) {
      throw uploadTooLarge()
    }
    chunks.push(chunk)
  }
  return Buffer.concat(chunks, size)
}

function uploadTooLarge(): HttpError {
  return new HttpError(413, 'The compressed report is larger than 4 MB')
}

async function decompress(compressed: Buffer): Promise<Buffer> {
  try {
    return await gunzipAsync(compressed, { maxOutputLength: MAX_REPORT_BYTES })
  } catch (error) {
    if (error instanceof Error && 'code' in error && error.code === 'ERR_BUFFER_TOO_LARGE') {
      throw new HttpError(413, 'The decoded report is larger than 32 MB')
    }
    throw new HttpError(400, 'The request body is not valid gzip')
  }
}

function validateReport(decoded: Buffer): void {
  let report: unknown
  try {
    report = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(decoded))
  } catch {
    throw new HttpError(400, 'The report is not valid UTF-8 JSON')
  }
  if (!isLagReport(report)) {
    throw new HttpError(422, 'The JSON is not a Better LagWatch report')
  }
}

function isLagReport(value: unknown): boolean {
  return (
    isObject(value) &&
    typeof value.server === 'string' &&
    typeof value.scope === 'string' &&
    typeof value.time === 'string' &&
    !Number.isNaN(Date.parse(value.time)) &&
    REQUIRED_NUMBERS.every((key) => Number.isFinite(value[key])) &&
    REQUIRED_ARRAYS.every((key) => Array.isArray(value[key])) &&
    OPTIONAL_ARRAYS.every((key) => value[key] === undefined || Array.isArray(value[key])) &&
    isObject(value.rows_by_kind) &&
    Object.values(value.rows_by_kind).every(Array.isArray)
  )
}

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}
