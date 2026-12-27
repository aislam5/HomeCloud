// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { Dashboard } from './Dashboard'
import { api } from '../api/client'

vi.mock('../api/client', () => ({
  api: { get: vi.fn() },
  errorMessage: (error: Error) => error.message,
}))
afterEach(cleanup)
beforeEach(() => vi.resetAllMocks())

describe('Dashboard', () => {
  it('shows loading, usage and an empty activity state', async () => {
    vi.mocked(api.get).mockResolvedValue({
      usedBytes: 0,
      limitBytes: 1000,
      fileCount: 0,
      folderCount: 0,
      recentActivity: [],
    })
    const browse = vi.fn()
    render(<Dashboard onBrowse={browse} />)
    expect(screen.getByRole('status').textContent).toContain('Loading')
    expect(await screen.findByRole('heading', { name: 'Storage used' })).toBeTruthy()
    expect(screen.getByText(/Your activity will appear/)).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Browse files' }))
    expect(browse).toHaveBeenCalledOnce()
  })

  it('retries after a failed request', async () => {
    vi.mocked(api.get)
      .mockRejectedValueOnce(new Error('Connection unavailable'))
      .mockResolvedValueOnce({
        usedBytes: 2,
        limitBytes: 10,
        fileCount: 1,
        folderCount: 0,
        recentActivity: [],
      })
    render(<Dashboard onBrowse={() => {}} />)
    expect((await screen.findByRole('alert')).textContent).toContain('Connection unavailable')
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByRole('progressbar')).toBeTruthy()
    expect(api.get).toHaveBeenCalledTimes(2)
  })
})
