// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { AdminView } from './AdminView'
import { api } from '../api/client'

vi.mock('../api/client', () => ({
  api: { get: vi.fn(), patch: vi.fn() },
  errorMessage: (error: Error) => error.message,
}))
const member = {
  id: 'member',
  username: 'alice',
  email: 'alice@example.test',
  role: 'USER',
  isActive: true,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
}
beforeEach(() => {
  vi.resetAllMocks()
  HTMLDialogElement.prototype.showModal = function () {
    this.setAttribute('open', '')
  }
  vi.mocked(api.get).mockResolvedValue({
    items: [member],
    page: 0,
    size: 20,
    totalItems: 1,
    totalPages: 1,
  })
})
afterEach(cleanup)

it('requires confirmation before deactivating an account', async () => {
  vi.mocked(api.patch).mockResolvedValue({ ...member, isActive: false })
  render(<AdminView currentUserId="admin" />)
  fireEvent.click(await screen.findByRole('button', { name: 'Deactivate alice' }))
  expect(api.patch).not.toHaveBeenCalled()
  fireEvent.click(screen.getByRole('button', { name: 'Cancel' }))
  expect(api.patch).not.toHaveBeenCalled()
  fireEvent.click(screen.getByRole('button', { name: 'Deactivate alice' }))
  fireEvent.click(screen.getByRole('button', { name: 'Confirm' }))
  await waitFor(() =>
    expect(api.patch).toHaveBeenCalledWith('/admin/users/member', { isActive: false }),
  )
  expect(await screen.findByText('alice deactivated.')).toBeTruthy()
})

it('rejects an unsafe quota number and displays an API failure', async () => {
  vi.mocked(api.patch).mockRejectedValue(new Error('Quota is below usage'))
  render(<AdminView currentUserId="admin" />)
  fireEvent.click(await screen.findByRole('button', { name: 'Set quota for alice' }))
  const input = screen.getByLabelText('New quota in bytes')
  fireEvent.change(input, { target: { value: '9007199254740992' } })
  fireEvent.click(screen.getByRole('button', { name: 'Save quota' }))
  expect((await screen.findByRole('alert')).textContent).toContain('Enter whole bytes')
  expect(api.patch).not.toHaveBeenCalled()
  fireEvent.change(input, { target: { value: '10' } })
  fireEvent.click(screen.getByRole('button', { name: 'Save quota' }))
  expect((await screen.findByRole('alert')).textContent).toContain('Quota is below usage')
})

it('disables changing the current administrator status', async () => {
  render(<AdminView currentUserId="member" />)
  const button = (await screen.findByRole('button', {
    name: 'Deactivate alice',
  })) as HTMLButtonElement
  expect(button.disabled).toBe(true)
})
