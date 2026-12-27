import { useEffect, useRef, useState, type FormEvent } from 'react'
import { api, errorMessage } from '../api/client'
import { formatBytes, formatDate } from '../api/format'
import type { AdminUser, Page } from '../api/types'

type Action = { user: AdminUser; type: 'quota' | 'status' }

export function AdminView({
  currentUserId,
  onChanged,
}: {
  currentUserId: string
  onChanged?: () => void
}) {
  const [page, setPage] = useState(0)
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<Page<AdminUser> | null>(null)
  const [error, setError] = useState('')
  const [action, setAction] = useState<Action | null>(null)
  const [quota, setQuota] = useState('')
  const [actionError, setActionError] = useState('')
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const dialog = useRef<HTMLDialogElement>(null)
  const mounted = useRef(true)
  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
    }
  }, [])
  useEffect(() => {
    if (action && dialog.current && !dialog.current.open) dialog.current.showModal()
  }, [action])
  useEffect(() => {
    const controller = new AbortController()
    setResult(null)
    setError('')
    void api.get<Page<AdminUser>>(`/admin/users?page=${page}&size=20`, controller.signal).then(
      (value) => {
        if (!controller.signal.aborted) setResult(value)
      },
      (failure) => {
        if (!controller.signal.aborted) setError(errorMessage(failure))
      },
    )
    return () => controller.abort()
  }, [page, revision])

  function begin(user: AdminUser, type: Action['type']) {
    setQuota('')
    setActionError('')
    setNotice('')
    setAction({ user, type })
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!action || busy) return
    if (action.type === 'quota' && (!/^\d+$/.test(quota) || !Number.isSafeInteger(Number(quota)))) {
      setActionError('Enter whole bytes from 0 to 9,007,199,254,740,991.')
      return
    }
    setBusy(true)
    setActionError('')
    try {
      if (action.type === 'quota') {
        await api.patch(`/admin/users/${action.user.id}/quota`, { limitBytes: Number(quota) })
      } else {
        await api.patch(`/admin/users/${action.user.id}`, { isActive: !action.user.isActive })
      }
      if (mounted.current) {
        setNotice(
          action.type === 'quota'
            ? `Quota for ${action.user.username} set to ${formatBytes(Number(quota))}.`
            : `${action.user.username} ${action.user.isActive ? 'deactivated' : 'activated'}.`,
        )
        setAction(null)
        setRevision((value) => value + 1)
        onChanged?.()
      }
    } catch (failure) {
      if (mounted.current) setActionError(errorMessage(failure))
    } finally {
      if (mounted.current) setBusy(false)
    }
  }

  return (
    <>
      <div className="page-heading">
        <div>
          <h1>People</h1>
          <p className="muted">Manage account access and storage allowances.</p>
        </div>
      </div>
      {notice && <p role="status">{notice}</p>}
      <section className="panel">
        {error ? (
          <>
            <p className="alert" role="alert">
              {error}
            </p>
            <button onClick={() => setRevision(revision + 1)}>Try again</button>
          </>
        ) : !result ? (
          <p role="status">Loading accounts…</p>
        ) : (
          <>
            {result.items.length === 0 ? (
              <p className="empty-state">No accounts on this page.</p>
            ) : (
              <div className="table-wrap">
                <table className="users-table">
                  <thead>
                    <tr>
                      <th>Account</th>
                      <th>Role</th>
                      <th>Status</th>
                      <th>Joined</th>
                      <th>Actions</th>
                    </tr>
                  </thead>
                  <tbody>
                    {result.items.map((user) => (
                      <tr key={user.id}>
                        <td>
                          <strong>{user.username}</strong>
                          <div className="muted">{user.email}</div>
                        </td>
                        <td>{user.role === 'ADMIN' ? 'Administrator' : 'Member'}</td>
                        <td>{user.isActive ? 'Active' : 'Inactive'}</td>
                        <td>{formatDate(user.createdAt)}</td>
                        <td>
                          <div className="actions">
                            <button
                              onClick={() => begin(user, 'quota')}
                              aria-label={`Set quota for ${user.username}`}
                            >
                              Set quota
                            </button>
                            <button
                              disabled={user.id === currentUserId}
                              onClick={() => begin(user, 'status')}
                              aria-label={`${user.isActive ? 'Deactivate' : 'Activate'} ${user.username}`}
                            >
                              {user.isActive ? 'Deactivate' : 'Activate'}
                            </button>
                          </div>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            <nav className="pagination" aria-label="Account pages">
              <button disabled={page === 0} onClick={() => setPage(page - 1)}>
                Previous
              </button>
              <span>
                Page {page + 1} of {Math.max(1, result.totalPages)}
              </span>
              <button disabled={page + 1 >= result.totalPages} onClick={() => setPage(page + 1)}>
                Next
              </button>
            </nav>
          </>
        )}
      </section>
      {action && (
        <dialog
          className="modal"
          ref={dialog}
          aria-labelledby="admin-action-title"
          onCancel={(event) => {
            event.preventDefault()
            if (!busy) setAction(null)
          }}
        >
          <form onSubmit={submit}>
            <h2 id="admin-action-title">
              {action.type === 'quota'
                ? 'Set storage quota'
                : `${action.user.isActive ? 'Deactivate' : 'Activate'} account`}
            </h2>
            <p>{action.user.username}</p>
            {action.type === 'quota' ? (
              <div className="form-field">
                <label htmlFor="quota-bytes">New quota in bytes</label>
                <input
                  id="quota-bytes"
                  inputMode="numeric"
                  value={quota}
                  onChange={(event) => setQuota(event.target.value)}
                  required
                  disabled={busy}
                  autoFocus
                />
                <p className="muted">
                  Whole bytes, up to 9,007,199,254,740,991. The new quota must cover existing files
                  and active uploads.
                </p>
              </div>
            ) : (
              <p>
                {action.user.isActive
                  ? 'This account will lose access on its next request.'
                  : 'This account will be able to sign in again.'}
              </p>
            )}
            {actionError && (
              <p role="alert" className="alert">
                {actionError}
              </p>
            )}
            <div className="actions">
              <button type="button" disabled={busy} onClick={() => setAction(null)}>
                Cancel
              </button>
              <button
                type="submit"
                className={action.type === 'status' && action.user.isActive ? 'danger' : 'primary'}
                disabled={busy}
              >
                {busy ? 'Saving…' : action.type === 'quota' ? 'Save quota' : 'Confirm'}
              </button>
            </div>
          </form>
        </dialog>
      )}
    </>
  )
}
