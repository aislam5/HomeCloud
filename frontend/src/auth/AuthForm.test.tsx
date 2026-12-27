// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { AuthForm } from './AuthForm'
import { api, resetCsrf } from '../api/client'

vi.mock('../api/client', () => ({
  api: { post: vi.fn() },
  resetCsrf: vi.fn(),
  errorMessage: (error: Error) => error.message,
}))
afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

async function fillAccount(interaction: ReturnType<typeof userEvent.setup>) {
  await interaction.type(screen.getByLabelText('Username'), 'local-user')
  await interaction.type(screen.getByLabelText('Password'), 'a-local-password')
}

describe('authentication form', () => {
  it('signs in and discards the pre-login CSRF token', async () => {
    const interaction = userEvent.setup()
    const user = {
      id: 'account',
      username: 'local-user',
      email: 'local@example.invalid',
      role: 'USER',
    }
    vi.mocked(api.post).mockResolvedValue(user)
    const signedIn = vi.fn()
    render(<AuthForm onSignedIn={signedIn} />)
    await fillAccount(interaction)
    await interaction.click(screen.getByRole('button', { name: 'Sign in' }))
    await waitFor(() => expect(signedIn).toHaveBeenCalledWith(user))
    expect(resetCsrf).toHaveBeenCalled()
    expect(api.post).toHaveBeenCalledWith('/auth/login', {
      username: 'local-user',
      password: 'a-local-password',
    })
  })

  it('registers a regular account then returns to sign in', async () => {
    const interaction = userEvent.setup()
    vi.mocked(api.post).mockResolvedValue({})
    render(<AuthForm onSignedIn={vi.fn()} />)
    await interaction.click(screen.getByRole('button', { name: 'Create an account' }))
    await fillAccount(interaction)
    await interaction.type(screen.getByLabelText('Email'), 'local@example.invalid')
    await interaction.click(screen.getByRole('button', { name: 'Create account' }))
    await screen.findByText('Your account is ready. Sign in to get started.')
    expect(screen.queryByLabelText('Email')).toBeNull()
    expect(api.post).toHaveBeenCalledWith('/auth/register', {
      username: 'local-user',
      email: 'local@example.invalid',
      password: 'a-local-password',
    })
  })

  it('shows failed authentication and allows another attempt', async () => {
    const interaction = userEvent.setup()
    vi.mocked(api.post).mockRejectedValue(new Error('Invalid credentials'))
    render(<AuthForm onSignedIn={vi.fn()} />)
    await fillAccount(interaction)
    await interaction.click(screen.getByRole('button', { name: 'Sign in' }))
    expect((await screen.findByRole('alert')).textContent).toBe('Invalid credentials')
    await waitFor(() =>
      expect((screen.getByRole('button', { name: 'Sign in' }) as HTMLButtonElement).disabled).toBe(
        false,
      ),
    )
  })
})
