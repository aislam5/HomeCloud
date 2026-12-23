import { afterEach, describe, expect, it, vi } from 'vitest'
import { checkHealth } from './checkHealth'

const fetchMock = vi.fn<typeof fetch>()

function requestHealth(signal = new AbortController().signal) {
  vi.stubGlobal('fetch', fetchMock)
  return checkHealth(signal)
}

function mockPendingRequest() {
  fetchMock.mockImplementation((_url, options) => {
    const signal = options?.signal
    if (!signal) throw new Error('Expected an abort signal')

    return new Promise((_resolve, reject) => {
      signal.addEventListener('abort', () => reject(signal.reason), { once: true })
    })
  })
}

afterEach(() => {
  vi.unstubAllGlobals()
  fetchMock.mockReset()
})

describe('checkHealth', () => {
  it('requests the relative API URL and accepts a healthy response', async () => {
    fetchMock.mockResolvedValue(Response.json({ status: 'UP' }))

    await expect(requestHealth()).resolves.toEqual({ status: 'UP' })
    expect(fetchMock).toHaveBeenCalledWith('/api/v1/health', {
      cache: 'no-store',
      headers: { Accept: 'application/json' },
      signal: expect.any(AbortSignal),
    })
  })

  it('rejects HTTP errors even when the body reports UP', async () => {
    fetchMock.mockResolvedValue(Response.json({ status: 'UP' }, { status: 503 }))

    await expect(requestHealth()).rejects.toThrow('HTTP 503')
  })

  it('propagates a network failure', async () => {
    fetchMock.mockRejectedValue(new TypeError('Connection refused'))

    await expect(requestHealth()).rejects.toThrow('Connection refused')
  })

  it.each([
    { body: { status: 'DOWN' } },
    { body: { status: true } },
    { body: {} },
    { body: null },
    { body: 'UP' },
    { body: [{ status: 'UP' }] },
  ])('rejects an invalid health payload $body', async ({ body }) => {
    fetchMock.mockResolvedValue(Response.json(body))

    await expect(requestHealth()).rejects.toThrow('Unexpected health response')
  })

  it('rejects a non-JSON response', async () => {
    fetchMock.mockResolvedValue(new Response('<!doctype html>'))

    await expect(requestHealth()).rejects.toThrow(SyntaxError)
  })

  it('rejects malformed JSON from a JSON response', async () => {
    fetchMock.mockResolvedValue(new Response('{"status":"UP"', {
      headers: { 'Content-Type': 'application/json' },
    }))

    await expect(requestHealth()).rejects.toThrow(SyntaxError)
  })

  it('passes cancellation to fetch when already aborted', async () => {
    const controller = new AbortController()
    fetchMock.mockImplementation(async (_url, options) => {
      options?.signal?.throwIfAborted()
      return Response.json({ status: 'UP' })
    })

    controller.abort()
    await expect(requestHealth(controller.signal)).rejects.toHaveProperty('name', 'AbortError')
  })

  it('cancels an in-flight request', async () => {
    mockPendingRequest()
    const controller = new AbortController()
    const request = requestHealth(controller.signal)
    expect(fetchMock).toHaveBeenCalledOnce()

    controller.abort()
    await expect(request).rejects.toHaveProperty('name', 'AbortError')
  })

  it('times out an in-flight request after five seconds', async () => {
    mockPendingRequest()

    await expect(requestHealth()).rejects.toHaveProperty('name', 'TimeoutError')
  }, 10_000)
})
