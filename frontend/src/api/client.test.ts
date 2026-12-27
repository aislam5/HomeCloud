import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api, ApiError, onSessionExpired, resetCsrf } from './client'

const response = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

describe('API client', () => {
  const request = vi.fn<typeof fetch>()
  beforeEach(() => {
    resetCsrf()
    request.mockReset()
    vi.stubGlobal('fetch', request)
  })
  afterEach(() => vi.unstubAllGlobals())

  it('uses the session cookie and CSRF header for a mutation', async () => {
    request
      .mockResolvedValueOnce(response({ headerName: 'X-CSRF-TOKEN', token: 'fresh-token' }))
      .mockResolvedValueOnce(response({ id: 'folder' }))
    await api.post('/folders', { name: 'Home' })
    expect(request.mock.calls[0][0]).toBe('/api/v1/auth/csrf')
    const [url, options] = request.mock.calls[1]
    expect(url).toBe('/api/v1/folders')
    expect(options?.credentials).toBe('same-origin')
    expect(new Headers(options?.headers).get('X-CSRF-TOKEN')).toBe('fresh-token')
    expect(options?.body).toBe('{"name":"Home"}')
  })

  it('preserves multipart framing and handles no-content responses', async () => {
    request
      .mockResolvedValueOnce(response({ headerName: 'X-CSRF-TOKEN', token: 'token' }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
    const form = new FormData()
    form.append('folderId', 'folder')
    form.append('file', new Blob(['bytes']), 'document.txt')
    await expect(api.post('/files', form)).resolves.toBeUndefined()
    expect(request.mock.calls[1][1]?.body).toBe(form)
    expect(new Headers(request.mock.calls[1][1]?.headers).has('Content-Type')).toBe(false)
  })

  it('refreshes the token on the next attempt after a forbidden response', async () => {
    request
      .mockResolvedValueOnce(response({ headerName: 'X-CSRF-TOKEN', token: 'old' }))
      .mockResolvedValueOnce(response({ code: 'FORBIDDEN', message: 'Denied' }, 403))
      .mockResolvedValueOnce(response({ id: 'account' }))
      .mockResolvedValueOnce(response({ headerName: 'X-CSRF-TOKEN', token: 'new' }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
    await expect(api.delete('/files/file')).rejects.toBeInstanceOf(ApiError)
    await api.delete('/files/file')
    expect(new Headers(request.mock.calls[4][1]?.headers).get('X-CSRF-TOKEN')).toBe('new')
    expect(request).toHaveBeenCalledTimes(5)
  })

  it('signals session expiry for protected reads, while login errors stay in the form', async () => {
    const expired = vi.fn()
    const stop = onSessionExpired(expired)
    request.mockResolvedValueOnce(response({ code: 'UNAUTHORIZED', message: 'Sign in' }, 401))
    await expect(api.get('/files')).rejects.toMatchObject({ status: 401 })
    expect(expired).toHaveBeenCalledTimes(1)
    stop()
  })

  it('cancels a mutation before transmission if its token request was still pending', async () => {
    const controller = new AbortController()
    request.mockResolvedValueOnce(response({ headerName: 'X-CSRF-TOKEN', token: 'token' }))
    controller.abort()
    await expect(api.post('/files', new FormData(), controller.signal)).rejects.toHaveProperty(
      'name',
      'AbortError',
    )
    expect(request).toHaveBeenCalledTimes(1)
  })

  it('ignores expired responses from a previous session', async () => {
    let finish!: (value: Response) => void
    request.mockReturnValueOnce(
      new Promise<Response>((resolve) => {
        finish = resolve
      }),
    )
    const expired = vi.fn()
    const stop = onSessionExpired(expired)
    const oldRead = api.get('/files')
    resetCsrf()
    finish(response({ code: 'UNAUTHORIZED' }, 401))
    await expect(oldRead).rejects.toMatchObject({ status: 401 })
    expect(expired).not.toHaveBeenCalled()
    stop()
  })

  it('ignores expired responses for an aborted view', async () => {
    let finish!: (value: Response) => void
    request.mockReturnValueOnce(
      new Promise<Response>((resolve) => {
        finish = resolve
      }),
    )
    const controller = new AbortController()
    const expired = vi.fn()
    const stop = onSessionExpired(expired)
    const oldRead = api.get('/files', controller.signal)
    controller.abort()
    finish(response({ code: 'UNAUTHORIZED' }, 401))
    await expect(oldRead).rejects.toMatchObject({ status: 401 })
    expect(expired).not.toHaveBeenCalled()
    stop()
  })

  it('rejects malformed successful JSON instead of returning null', async () => {
    request.mockResolvedValueOnce(new Response('broken json', { status: 200 }))
    await expect(api.get('/files')).rejects.toBeInstanceOf(SyntaxError)
    request.mockResolvedValueOnce(response(null))
    await expect(api.get('/files')).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
  })
})
