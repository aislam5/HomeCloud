interface CsrfToken {
  headerName: string
  token: string
}

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

let csrf: Promise<CsrfToken> | undefined
let onExpired: (() => void) | undefined
let sessionGeneration = 0

export function resetCsrf() {
  csrf = undefined
  sessionGeneration++
}

export function onSessionExpired(handler: () => void) {
  onExpired = handler
  return () => {
    if (onExpired === handler) onExpired = undefined
  }
}

async function read<T>(response: Response): Promise<T> {
  if (response.status === 204) return undefined as T
  const body = response.ok ? await response.json() : await response.json().catch(() => null)
  if (!response.ok) {
    throw new ApiError(
      response.status,
      body?.code ?? 'REQUEST_FAILED',
      typeof body?.message === 'string' ? body.message : 'The request could not be completed.',
    )
  }
  if (body === null || typeof body !== 'object') {
    throw new ApiError(
      502,
      'INVALID_RESPONSE',
      'HomeCloud sent an invalid response. Please try again.',
    )
  }
  return body as T
}

async function token(): Promise<CsrfToken> {
  if (!csrf) {
    const pending = fetch('/api/v1/auth/csrf', {
      credentials: 'same-origin',
      signal: AbortSignal.timeout(30_000),
    }).then(read<CsrfToken>)
    csrf = pending
    void pending.catch(() => {
      if (csrf === pending) csrf = undefined
    })
  }
  return csrf
}

async function request<T>(
  method: string,
  path: string,
  body?: unknown,
  signal?: AbortSignal,
): Promise<T> {
  const generation = sessionGeneration
  const headers = new Headers({ Accept: 'application/json' })
  const multipart = body instanceof FormData
  if (body !== undefined && !multipart) headers.set('Content-Type', 'application/json')
  if (method !== 'GET') {
    const current = await token()
    signal?.throwIfAborted()
    if (generation !== sessionGeneration)
      throw new DOMException('The session changed.', 'AbortError')
    headers.set(current.headerName, current.token)
  }
  // Transfers use their explicit cancel signal instead of the short JSON timeout.
  const timeout = multipart ? undefined : AbortSignal.timeout(30_000)
  const effectiveSignal =
    signal && timeout ? AbortSignal.any([signal, timeout]) : (signal ?? timeout)
  const response = await fetch('/api/v1' + path, {
    method,
    headers,
    credentials: 'same-origin',
    signal: effectiveSignal,
    body: body === undefined ? undefined : multipart ? (body as FormData) : JSON.stringify(body),
  })
  const currentSession = () => generation === sessionGeneration && !effectiveSignal?.aborted
  if (response.status === 403 && currentSession()) csrf = undefined
  let expired = response.status === 401
  if (response.status === 403 && !path.startsWith('/auth/') && currentSession()) {
    try {
      const timeout = AbortSignal.timeout(30_000)
      const probeSignal = effectiveSignal ? AbortSignal.any([effectiveSignal, timeout]) : timeout
      const account = await fetch('/api/v1/auth/me', {
        credentials: 'same-origin',
        signal: probeSignal,
      })
      expired = account.status === 401
    } catch {
      /* Preserve the original response if the session check cannot reach the server. */
    }
  }
  if (expired && path !== '/auth/login' && currentSession()) {
    csrf = undefined
    sessionGeneration++
    onExpired?.()
  }
  return read<T>(response)
}

export const api = {
  get: <T>(path: string, signal?: AbortSignal) => request<T>('GET', path, undefined, signal),
  post: <T>(path: string, body?: unknown, signal?: AbortSignal) =>
    request<T>('POST', path, body, signal),
  patch: <T>(path: string, body: unknown) => request<T>('PATCH', path, body),
  delete: (path: string) => request<void>('DELETE', path),
}

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.code === 'DELETE_PENDING')
      return 'Deletion is pending. HomeCloud will retry it automatically.'
    if (error.status === 429) return 'Too many requests. Wait a minute and try again.'
    return error.message
  }
  if (error instanceof DOMException && error.name === 'AbortError')
    return 'The operation was canceled.'
  if (error instanceof DOMException && error.name === 'TimeoutError')
    return 'The request timed out. Please try again.'
  return 'HomeCloud could not reach the server. Check the connection and try again.'
}
