import { useEffect, useState } from 'react'
import { api, errorMessage } from '../api/client'
import { activityLabel, formatDate } from '../api/format'
import type { ActivityEntry, Page } from '../api/types'

export function ActivityView() {
  const [page, setPage] = useState(0)
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<Page<ActivityEntry> | null>(null)
  const [error, setError] = useState('')
  useEffect(() => {
    const controller = new AbortController()
    setResult(null)
    setError('')
    void api.get<Page<ActivityEntry>>(`/activity?page=${page}&size=20`, controller.signal).then(
      (value) => {
        if (!controller.signal.aborted) setResult(value)
      },
      (failure) => {
        if (!controller.signal.aborted) setError(errorMessage(failure))
      },
    )
    return () => controller.abort()
  }, [page, revision])
  return (
    <>
      <div className="page-heading">
        <div>
          <h1>Activity</h1>
          <p className="muted">A history of changes in your cloud.</p>
        </div>
      </div>
      <section className="panel">
        {error ? (
          <>
            <p className="alert" role="alert">
              {error}
            </p>
            <button onClick={() => setRevision(revision + 1)}>Try again</button>
          </>
        ) : !result ? (
          <p role="status">Loading activity…</p>
        ) : (
          <>
            {result.items.length === 0 ? (
              <p className="empty-state">No activity on this page.</p>
            ) : (
              <ul className="activity-list">
                {result.items.map((entry) => (
                  <li className="activity-item" key={entry.id}>
                    <span>{activityLabel(entry.action)}</span>
                    <time dateTime={entry.createdAt}>{formatDate(entry.createdAt)}</time>
                  </li>
                ))}
              </ul>
            )}
            <nav className="pagination" aria-label="Activity pages">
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
    </>
  )
}
