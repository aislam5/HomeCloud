// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { ActivityView } from './ActivityView'
import { api } from '../api/client'

vi.mock('../api/client', () => ({
  api: { get: vi.fn() },
  errorMessage: (error: Error) => error.message,
}))
afterEach(() => {
  cleanup()
  vi.resetAllMocks()
})

it('changes pages and handles an empty page', async () => {
  vi.mocked(api.get)
    .mockResolvedValueOnce({
      items: [{ id: 'one', action: 'FILE_UPLOADED', createdAt: '2026-01-01T00:00:00Z' }],
      page: 0,
      size: 20,
      totalItems: 21,
      totalPages: 2,
    })
    .mockResolvedValueOnce({ items: [], page: 1, size: 20, totalItems: 20, totalPages: 1 })
  render(<ActivityView />)
  await screen.findByText('Page 1 of 2')
  fireEvent.click(screen.getByRole('button', { name: 'Next' }))
  await screen.findByText('No activity on this page.')
  await waitFor(() =>
    expect(api.get).toHaveBeenLastCalledWith('/activity?page=1&size=20', expect.any(AbortSignal)),
  )
})
