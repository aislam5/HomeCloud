import { useState, type FormEvent } from 'react'
import { api, errorMessage, resetCsrf } from '../api/client'
import type { User } from '../api/types'

export function AuthForm({
  onSignedIn,
  notice,
}: {
  onSignedIn: (user: User) => void
  notice?: string
}) {
  const [register, setRegister] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const form = event.currentTarget
    const values = new FormData(form)
    setBusy(true)
    setError('')
    setMessage('')
    try {
      const username = String(values.get('username'))
      const password = String(values.get('password'))
      if (register) {
        await api.post<User>('/auth/register', {
          username,
          email: String(values.get('email')),
          password,
        })
        form.reset()
        setRegister(false)
        setMessage('Your account is ready. Sign in to get started.')
      } else {
        const user = await api.post<User>('/auth/login', { username, password })
        resetCsrf()
        form.reset()
        onSignedIn(user)
      }
    } catch (failure) {
      setError(errorMessage(failure))
    } finally {
      setBusy(false)
    }
  }

  return (
    <main className="auth-layout">
      <section className="auth-intro">
        <a className="brand" href="#files">
          <span className="brand-mark" aria-hidden="true">
            H
          </span>
          HomeCloud
        </a>
        <div className="auth-art" aria-hidden="true">
          <span className="cloud-shape" />
          <span className="cloud-orbit" />
          <span className="art-folder">↥</span>
        </div>
        <h1>Your files, at home.</h1>
        <p>Store and organize files on your own private server.</p>
      </section>
      <section className="auth-panel">
        <div className="auth-card">
          <h2>{register ? 'Create your account' : 'Welcome home'}</h2>
          <p className="muted">
            {register ? 'Make room for what matters.' : 'Sign in to your HomeCloud.'}
          </p>
          {notice && (
            <p className="alert" role="status">
              {notice}
            </p>
          )}
          {message && (
            <p className="success" role="status">
              {message}
            </p>
          )}
          {error && (
            <p className="alert" role="alert">
              {error}
            </p>
          )}
          <form onSubmit={submit}>
            <label className="form-field">
              Username
              <input
                name="username"
                autoComplete="username"
                required
                minLength={3}
                maxLength={50}
                disabled={busy}
              />
            </label>
            {register && (
              <label className="form-field">
                Email
                <input
                  name="email"
                  type="email"
                  autoComplete="email"
                  required
                  maxLength={255}
                  disabled={busy}
                />
              </label>
            )}
            <label className="form-field">
              Password
              <input
                name="password"
                type="password"
                autoComplete={register ? 'new-password' : 'current-password'}
                required
                minLength={register ? 12 : undefined}
                disabled={busy}
              />
            </label>
            {register && (
              <p className="field-help">Use at least 12 characters and at most 72 UTF-8 bytes.</p>
            )}
            <button className="button primary auth-submit" disabled={busy}>
              {busy ? 'Please wait…' : register ? 'Create account' : 'Sign in'}
            </button>
          </form>
          <p className="auth-switch">
            {register ? 'Already have an account?' : 'New to HomeCloud?'}{' '}
            <button
              className="text-button"
              disabled={busy}
              onClick={() => {
                setRegister(!register)
                setError('')
                setMessage('')
              }}
            >
              {register ? 'Sign in' : 'Create an account'}
            </button>
          </p>
        </div>
      </section>
    </main>
  )
}
