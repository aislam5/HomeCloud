// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { App } from './App'
import { api, ApiError } from './api/client'

const session = vi.hoisted(() => ({ expired: undefined as (() => void) | undefined }))
vi.mock('./api/client', () => ({
  api: { get: vi.fn(), post: vi.fn() },
  resetCsrf: vi.fn(),
  onSessionExpired: (handler: () => void) => {
    session.expired = handler
    return () => {
      session.expired = undefined
    }
  },
  ApiError: class extends Error {
    constructor(
      public status: number,
      public code: string,
      message: string,
    ) {
      super(message)
    }
  },
  errorMessage: (error: Error) => error.message,
}))
vi.mock('./files/FileBrowser', () => ({
  FileBrowser: ({ onChanged }: { onChanged: () => void }) => (
    <button onClick={onChanged}>Refresh files</button>
  ),
}))
vi.mock('./dashboard/Dashboard', () => ({ Dashboard: () => <h1>Overview content</h1> }))
vi.mock('./activity/ActivityView', () => ({ ActivityView: () => <h1>Activity content</h1> }))
vi.mock('./admin/AdminView', () => ({ AdminView: () => <h1>People content</h1> }))

const user = { id: 'account', username: 'local-user', email: 'local@example.invalid', role: 'USER' }
beforeEach(() => {
  vi.clearAllMocks()
  window.location.hash = 'files'
  vi.mocked(api.get).mockImplementation((path) =>
    Promise.resolve(path === '/auth/me' ? user : { usedBytes: 3, limitBytes: 100 }),
  )
})
afterEach(cleanup)

it('restores a session and preserves the file view when refreshing storage usage', async () => {
  render(<App />)
  fireEvent.click(await screen.findByRole('button', { name: 'Refresh files' }))
  await waitFor(() =>
    expect(api.get).toHaveBeenCalledWith('/dashboard/summary', expect.any(AbortSignal)),
  )
  expect(screen.getByRole('button', { name: 'Refresh files' })).toBeTruthy()
  expect(vi.mocked(api.get).mock.calls.filter(([path]) => path === '/auth/me')).toHaveLength(1)
  expect(screen.queryByRole('link', { name: 'People' })).toBeNull()
})

it('clears private views when the session expires', async () => {
  render(<App />)
  await screen.findByRole('button', { name: 'Refresh files' })
  act(() => session.expired?.())
  expect(await screen.findByLabelText('Username')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Refresh files' })).toBeNull()
})

it('returns to sign-in when logout reports an expired session', async () => {
  vi.mocked(api.post).mockRejectedValue(new ApiError(401, 'UNAUTHORIZED', 'Sign in'))
  render(<App />)
  fireEvent.click(await screen.findByRole('button', { name: 'Sign out' }))
  expect(await screen.findByLabelText('Username')).toBeTruthy()
  expect(screen.queryByText('HomeCloud is unavailable')).toBeNull()
})

it('moves keyboard focus to content without changing the selected view', async () => {
  window.location.hash = 'overview'
  render(<App />)
  await screen.findByText('Overview content')
  fireEvent.click(screen.getByRole('link', { name: 'Skip to content' }))
  expect(document.activeElement?.id).toBe('main-content')
  expect(screen.getByText('Overview content')).toBeTruthy()
})
