import { useEffect, useState } from 'react'
import { api, errorMessage } from '../api/client'
import { activityLabel, formatBytes, formatDate } from '../api/format'
import type { Summary } from '../api/types'

export function Dashboard({ onBrowse }: { onBrowse: () => void }) {
  const [summary, setSummary] = useState<Summary | null>(null)
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    setError('')
    setSummary(null)
    void api.get<Summary>('/dashboard/summary', controller.signal).then(
      (result) => {
        if (!controller.signal.aborted) setSummary(result)
      },
      (failure) => {
        if (!controller.signal.aborted) setError(errorMessage(failure))
      },
    )
    return () => controller.abort()
  }, [revision])

  if (error)
    return (
      <div className="panel">
        <p role="alert" className="alert">
          {error}
        </p>
        <button onClick={() => setRevision(revision + 1)}>Try again</button>
      </div>
    )
  if (!summary) return <p role="status">Loading overview…</p>

  const percent =
    summary.limitBytes > 0 ? Math.min(100, (summary.usedBytes / summary.limitBytes) * 100) : 0
  return (
    <>
      <div className="page-heading">
        <div>
          <h1>Your cloud, at a glance</h1>
          <p className="muted">Storage and recent changes across your files.</p>
        </div>
        <button className="primary" onClick={onBrowse}>
          Browse files
        </button>
      </div>
      <div className="metric-grid">
        <section className="panel metric-card">
          <h2>Storage used</h2>
          <strong>{formatBytes(summary.usedBytes)}</strong>
          <p className="muted">of {formatBytes(summary.limitBytes)}</p>
          <div
            className="usage-track"
            role="progressbar"
            aria-label="Storage used"
            aria-valuenow={Math.round(percent)}
            aria-valuemin={0}
            aria-valuemax={100}
          >
            <div className="usage-fill" style={{ width: `${percent}%` }} />
          </div>
        </section>
        <section className="panel metric-card">
          <h2>Files</h2>
          <strong>{summary.fileCount.toLocaleString()}</strong>
          <p className="muted">Available in your cloud</p>
        </section>
        <section className="panel metric-card">
          <h2>Folders</h2>
          <strong>{summary.folderCount.toLocaleString()}</strong>
          <p className="muted">Keeping things organized</p>
        </section>
      </div>
      <section className="panel">
        <h2>Recent activity</h2>
        {summary.recentActivity.length === 0 ? (
          <p className="empty-state">
            Your activity will appear here after you add files or folders.
          </p>
        ) : (
          <ul className="activity-list">
            {summary.recentActivity.map((entry) => (
              <li className="activity-item" key={entry.id}>
                <span>{activityLabel(entry.action)}</span>
                <time dateTime={entry.createdAt}>{formatDate(entry.createdAt)}</time>
              </li>
            ))}
          </ul>
        )}
      </section>
    </>
  )
}
