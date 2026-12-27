import { useEffect, useRef, useState } from 'react'
import { api, ApiError, errorMessage, onSessionExpired, resetCsrf } from './api/client'
import type { Summary, User } from './api/types'
import { formatBytes } from './api/format'
import { AuthForm } from './auth/AuthForm'
import { FileBrowser } from './files/FileBrowser'
import { Dashboard } from './dashboard/Dashboard'
import { ActivityView } from './activity/ActivityView'
import { AdminView } from './admin/AdminView'
import './styles.css'

type View = 'files' | 'overview' | 'activity' | 'admin'

function currentView(): View {
  const value = window.location.hash.slice(1)
  return value === 'overview' || value === 'activity' || value === 'admin' ? value : 'files'
}

export function App() {
  const [user, setUser] = useState<User | null>(null)
  const [checking, setChecking] = useState(true)
  const [loadError, setLoadError] = useState('')
  const [notice, setNotice] = useState('')
  const [view, setView] = useState<View>(currentView)
  const [usage, setUsage] = useState<Summary | null>(null)
  const [revision, setRevision] = useState(0)
  const [sessionRetry, setSessionRetry] = useState(0)
  const [signingOut, setSigningOut] = useState(false)
  const content = useRef<HTMLElement>(null)

  useEffect(
    () =>
      onSessionExpired(() => {
        if (user) setNotice('Your session has ended. Sign in again to continue.')
        setUser(null)
        setUsage(null)
      }),
    [user],
  )

  useEffect(() => {
    const controller = new AbortController()
    setChecking(true)
    setLoadError('')
    api
      .get<User>('/auth/me', controller.signal)
      .then((account) => {
        if (!controller.signal.aborted) setUser(account)
      })
      .catch((error) => {
        if (!controller.signal.aborted && !(error instanceof ApiError && error.status === 401))
          setLoadError(errorMessage(error))
      })
      .finally(() => {
        if (!controller.signal.aborted) setChecking(false)
      })
    return () => controller.abort()
  }, [sessionRetry])

  useEffect(() => {
    const change = () => setView(currentView())
    window.addEventListener('hashchange', change)
    return () => window.removeEventListener('hashchange', change)
  }, [])

  useEffect(() => {
    if (!user) return
    const controller = new AbortController()
    api
      .get<Summary>('/dashboard/summary', controller.signal)
      .then((result) => {
        if (!controller.signal.aborted) setUsage(result)
      })
      .catch(() => {
        /* Feature pages surface read errors. */
      })
    return () => controller.abort()
  }, [user, revision])

  async function signOut() {
    setSigningOut(true)
    setLoadError('')
    try {
      await api.post('/auth/logout')
      resetCsrf()
      setUser(null)
      setUsage(null)
      setNotice('You have signed out.')
    } catch (error) {
      let expired = error instanceof ApiError && error.status === 401
      if (error instanceof ApiError && error.status === 403) {
        try {
          await api.get<User>('/auth/me')
        } catch (failure) {
          expired = failure instanceof ApiError && failure.status === 401
        }
      }
      if (expired) {
        resetCsrf()
        setUser(null)
        setUsage(null)
        setNotice('Your session has ended. Sign in again to continue.')
      } else setLoadError(errorMessage(error))
    } finally {
      setSigningOut(false)
    }
  }

  function navigate(next: View) {
    window.location.hash = next
    setView(next)
  }

  if (checking)
    return (
      <main className="startup">
        <span className="brand-mark">H</span>
        <p role="status">Opening HomeCloud…</p>
      </main>
    )
  if (!user && loadError)
    return (
      <main className="startup">
        <h1>HomeCloud is unavailable</h1>
        <p role="alert">{loadError}</p>
        <button className="button primary" onClick={() => setSessionRetry((value) => value + 1)}>
          Try again
        </button>
      </main>
    )
  if (!user)
    return (
      <AuthForm
        notice={notice}
        onSignedIn={(account) => {
          setNotice('')
          setUser(account)
          navigate('files')
        }}
      />
    )

  const selectedView = view === 'admin' && user.role !== 'ADMIN' ? 'files' : view
  const ratio = usage
    ? Math.min(100, usage.limitBytes === 0 ? 0 : (usage.usedBytes / usage.limitBytes) * 100)
    : 0
  return (
    <div className="app-layout">
      <a
        className="skip-link"
        href="#main-content"
        onClick={(event) => {
          event.preventDefault()
          content.current?.focus()
        }}
      >
        Skip to content
      </a>
      <aside className="sidebar">
        <a className="brand" href="#files">
          <span className="brand-mark" aria-hidden="true">
            H
          </span>
          HomeCloud
        </a>
        <nav aria-label="Main navigation">
          {[
            ['files', '▤', 'My files'],
            ['overview', '▦', 'Overview'],
            ['activity', '↗', 'Activity'],
            ...(user.role === 'ADMIN' ? [['admin', '◎', 'People']] : []),
          ].map(([id, icon, title]) => (
            <a
              key={id}
              href={'#' + id}
              className={selectedView === id ? 'nav-link active' : 'nav-link'}
              aria-current={selectedView === id ? 'page' : undefined}
            >
              <span aria-hidden="true">{icon}</span>
              {title}
            </a>
          ))}
        </nav>
        <div className="sidebar-bottom">
          {usage && (
            <div className="sidebar-storage">
              <p>
                Storage <span>{formatBytes(usage.usedBytes)}</span>
              </p>
              <div className="usage-track">
                <span className="usage-fill" style={{ width: `${ratio}%` }} />
              </div>
              <small>
                {formatBytes(usage.usedBytes)} of {formatBytes(usage.limitBytes)} used
              </small>
            </div>
          )}
          <div className="profile">
            <span className="avatar" aria-hidden="true">
              {user.username.slice(0, 1).toUpperCase()}
            </span>
            <div>
              <strong>{user.username}</strong>
              <small>{user.role === 'ADMIN' ? 'Administrator' : 'Personal account'}</small>
            </div>
            <button className="text-button" disabled={signingOut} onClick={signOut}>
              Sign out
            </button>
          </div>
        </div>
      </aside>
      <div className="workspace">
        <header className="topbar">
          <span>Personal workspace</span>
          <span className="private-note">
            <i aria-hidden="true" />
            Private cloud
          </span>
        </header>
        <main id="main-content" className="main-content" key={user.id} ref={content} tabIndex={-1}>
          {loadError && (
            <p className="alert" role="alert">
              {loadError}
            </p>
          )}
          {selectedView === 'files' && (
            <FileBrowser onChanged={() => setRevision((value) => value + 1)} />
          )}
          {selectedView === 'overview' && <Dashboard onBrowse={() => navigate('files')} />}
          {selectedView === 'activity' && <ActivityView />}
          {selectedView === 'admin' && (
            <AdminView
              currentUserId={user.id}
              onChanged={() => setRevision((value) => value + 1)}
            />
          )}
        </main>
      </div>
    </div>
  )
}
