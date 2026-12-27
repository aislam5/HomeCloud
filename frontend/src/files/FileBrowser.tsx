import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { api, errorMessage } from '../api/client'
import type { FileEntry, FolderEntry, Page } from '../api/types'

type Item = { kind: 'file'; entry: FileEntry } | { kind: 'folder'; entry: FolderEntry }
type Action = { type: 'create' } | { type: 'rename' | 'move' | 'delete'; item: Item }
const emptyPage = <T,>(): Page<T> => ({
  items: [],
  page: 0,
  size: 20,
  totalItems: 0,
  totalPages: 0,
})
const directoryQuery = (field: string, id: string | null, page: number) =>
  `?page=${page}&size=20${id ? `&${field}=${encodeURIComponent(id)}` : ''}`

function Modal({
  title,
  children,
  close,
  busy = false,
}: {
  title: string
  children: ReactNode
  close: () => void
  busy?: boolean
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const element = dialog.current
    const previous = document.activeElement as HTMLElement | null
    element?.showModal()
    return () => {
      element?.close()
      previous?.focus()
    }
  }, [])
  return (
    <dialog
      ref={dialog}
      className="modal"
      aria-label={title}
      onCancel={(event) => {
        event.preventDefault()
        if (!busy) close()
      }}
    >
      <div className="toolbar">
        <h2>{title}</h2>
        <button type="button" disabled={busy} onClick={close} aria-label="Close dialog">
          ×
        </button>
      </div>
      {children}
    </dialog>
  )
}

function Pagination({
  page,
  count,
  change,
}: {
  page: number
  count: number
  change: (page: number) => void
}) {
  if (count <= 1) return null
  return (
    <nav className="pagination" aria-label="Page navigation">
      <button disabled={page === 0} onClick={() => change(page - 1)}>
        Previous
      </button>
      <span>
        Page {page + 1} of {count}
      </span>
      <button disabled={page + 1 >= count} onClick={() => change(page + 1)}>
        Next
      </button>
    </nav>
  )
}

function DestinationPicker({ item, select }: { item: Item; select: (id: string | null) => void }) {
  const [path, setPath] = useState<FolderEntry[]>([])
  const [page, setPage] = useState(0)
  const [folders, setFolders] = useState(emptyPage<FolderEntry>())
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(true)
  const [retry, setRetry] = useState(0)
  const current = path.at(-1)?.id ?? null
  useEffect(() => {
    const controller = new AbortController()
    setLoading(true)
    setError('')
    void api
      .get<Page<FolderEntry>>(
        '/folders' + directoryQuery('parentId', current, page),
        controller.signal,
      )
      .then((value) => {
        if (!controller.signal.aborted) setFolders(value)
      })
      .catch((failure) => {
        if (!controller.signal.aborted) setError(errorMessage(failure))
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false)
      })
    return () => controller.abort()
  }, [current, page, retry])
  return (
    <div className="destination-picker">
      <p className="muted">Choose a destination folder.</p>
      <nav className="breadcrumbs" aria-label="Destination location">
        <button
          type="button"
          onClick={() => {
            setPath([])
            setPage(0)
          }}
        >
          My files
        </button>
        {path.map((folder, index) => (
          <button
            type="button"
            key={folder.id}
            onClick={() => {
              setPath(path.slice(0, index + 1))
              setPage(0)
            }}
          >
            {folder.name}
          </button>
        ))}
      </nav>
      {loading ? (
        <p role="status">Loading folders…</p>
      ) : error ? (
        <div role="alert">
          {error}{' '}
          <button type="button" onClick={() => setRetry(retry + 1)}>
            Retry
          </button>
        </div>
      ) : (
        <>
          <div className="destination-list">
            {folders.items
              .filter((folder) => item.kind !== 'folder' || folder.id !== item.entry.id)
              .map((folder) => (
                <button
                  type="button"
                  key={folder.id}
                  onClick={() => {
                    setPath([...path, folder])
                    setPage(0)
                  }}
                >
                  <span className="folder-icon" aria-hidden="true" />
                  {folder.name} <span aria-hidden="true">›</span>
                </button>
              ))}
          </div>
          {folders.items.length === 0 && <p className="muted">No child folders.</p>}
          <Pagination page={page} count={folders.totalPages} change={setPage} />
        </>
      )}
      <button
        type="button"
        className="primary"
        disabled={loading || Boolean(error)}
        onClick={() => select(current)}
      >
        Move here
      </button>
    </div>
  )
}

export function FileBrowser({ onChanged }: { onChanged: () => void }) {
  const [path, setPath] = useState<FolderEntry[]>([])
  const [filePage, setFilePage] = useState(0)
  const [folderPage, setFolderPage] = useState(0)
  const [files, setFiles] = useState(emptyPage<FileEntry>())
  const [folders, setFolders] = useState(emptyPage<FolderEntry>())
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [revision, setRevision] = useState(0)
  const [action, setAction] = useState<Action | null>(null)
  const [name, setName] = useState('')
  const [actionError, setActionError] = useState('')
  const [busy, setBusy] = useState(false)
  const [uploading, setUploading] = useState(false)
  const [uploadProgress, setUploadProgress] = useState('')
  const upload = useRef<AbortController | null>(null)
  const alive = useRef(true)
  const current = path.at(-1)?.id ?? null
  useEffect(() => {
    alive.current = true
    return () => {
      alive.current = false
      upload.current?.abort()
    }
  }, [])
  useEffect(() => {
    const controller = new AbortController()
    setLoading(true)
    setError('')
    setFiles(emptyPage())
    setFolders(emptyPage())
    void Promise.all([
      api.get<Page<FileEntry>>(
        '/files' + directoryQuery('folderId', current, filePage),
        controller.signal,
      ),
      api.get<Page<FolderEntry>>(
        '/folders' + directoryQuery('parentId', current, folderPage),
        controller.signal,
      ),
    ])
      .then(([newFiles, newFolders]) => {
        if (!controller.signal.aborted) {
          setFiles(newFiles)
          setFolders(newFolders)
        }
      })
      .catch((failure) => {
        if (!controller.signal.aborted) setError(errorMessage(failure))
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false)
      })
    return () => controller.abort()
  }, [current, filePage, folderPage, revision])

  function changed() {
    setFilePage(0)
    setFolderPage(0)
    setRevision((value) => value + 1)
    onChanged()
  }
  function openAction(next: Action) {
    setActionError('')
    setName(next.type === 'create' ? '' : next.item.entry.name)
    setAction(next)
  }
  async function perform(destination?: string | null) {
    if (!action || busy) return
    setBusy(true)
    setActionError('')
    try {
      if (action.type === 'create') await api.post('/folders', { name, parentId: current })
      else {
        const resource = `/${action.item.kind === 'file' ? 'files' : 'folders'}/${action.item.entry.id}`
        if (action.type === 'delete') await api.delete(resource)
        else if (action.type === 'rename') await api.patch(resource, { name })
        else
          await api.patch(
            resource,
            action.item.kind === 'file' ? { folderId: destination } : { parentId: destination },
          )
      }
      if (alive.current) {
        setAction(null)
        setNotice('Changes saved.')
        changed()
      }
    } catch (failure) {
      if (alive.current) {
        setActionError(errorMessage(failure))
        changed()
      }
    } finally {
      if (alive.current) setBusy(false)
    }
  }
  async function uploadFiles(selected: FileList | null) {
    if (!selected?.length || uploading) return
    const chosen = Array.from(selected)
    const controller = new AbortController()
    upload.current = controller
    setUploading(true)
    setError('')
    setNotice('')
    let completed = 0
    try {
      for (const file of chosen) {
        setUploadProgress(`Uploading ${file.name} (${completed + 1} of ${chosen.length})`)
        const body = new FormData()
        if (current) body.append('folderId', current)
        body.append('file', file)
        await api.post('/files', body, controller.signal)
        completed++
      }
      if (alive.current)
        setNotice(`${completed} ${completed === 1 ? 'file uploaded' : 'files uploaded'}.`)
    } catch (failure) {
      if (alive.current)
        setNotice(
          controller.signal.aborted
            ? `Upload canceled. ${completed} completed. A file already received by the server may still finish.`
            : `${completed} completed. ${errorMessage(failure)}`,
        )
    } finally {
      if (alive.current) {
        setUploading(false)
        setUploadProgress('')
        changed()
      }
      upload.current = null
    }
  }
  function navigate(next: FolderEntry[]) {
    setPath(next)
    setFilePage(0)
    setFolderPage(0)
    setNotice('')
  }
  function itemActions(item: Item) {
    return (
      <div className="row-actions">
        <button
          disabled={busy || uploading}
          onClick={() => openAction({ type: 'rename', item })}
          aria-label={`Rename ${item.entry.name}`}
        >
          Rename
        </button>
        <button
          disabled={busy || uploading}
          onClick={() => openAction({ type: 'move', item })}
          aria-label={`Move ${item.entry.name}`}
        >
          Move
        </button>
        <button
          className="danger-text"
          disabled={busy || uploading}
          onClick={() => openAction({ type: 'delete', item })}
          aria-label={`Delete ${item.entry.name}`}
        >
          Delete
        </button>
      </div>
    )
  }
  return (
    <section className="file-browser">
      <div className="toolbar file-toolbar">
        <div>
          <h1>My files</h1>
        </div>
        <div className="actions">
          <button disabled={uploading || busy} onClick={() => openAction({ type: 'create' })}>
            New folder
          </button>
          <label className={`button primary${uploading ? ' disabled' : ''}`}>
            Upload files
            <input
              aria-label="Upload files"
              type="file"
              multiple
              disabled={uploading || busy}
              onChange={(event) => {
                void uploadFiles(event.target.files)
                event.target.value = ''
              }}
            />
          </label>
        </div>
      </div>
      <nav className="breadcrumbs" aria-label="Current folder">
        <button disabled={uploading} onClick={() => navigate([])}>
          My files
        </button>
        {path.map((folder, index) => (
          <button
            disabled={uploading}
            key={folder.id}
            onClick={() => navigate(path.slice(0, index + 1))}
          >
            {folder.name}
          </button>
        ))}
      </nav>
      {notice && (
        <p className="alert" role="status">
          {notice}
        </p>
      )}
      {uploading && (
        <div className="alert" role="status">
          {uploadProgress} <button onClick={() => upload.current?.abort()}>Cancel upload</button>
        </div>
      )}
      {loading ? (
        <p role="status">Loading your files…</p>
      ) : error ? (
        <div className="alert" role="alert">
          {error} <button onClick={() => setRevision(revision + 1)}>Retry</button>
        </div>
      ) : (
        <>
          <div className="section-heading">
            <h2>Folders</h2>
            <span className="muted">{folders.totalItems}</span>
          </div>
          <div className="folder-grid">
            {folders.items.map((folder) => (
              <article className="folder-card" key={folder.id}>
                <button
                  className="folder-open"
                  disabled={uploading}
                  onClick={() => navigate([...path, folder])}
                >
                  <span className="folder-icon" aria-hidden="true" />
                  <strong>{folder.name}</strong>
                </button>
                {itemActions({ kind: 'folder', entry: folder })}
              </article>
            ))}
          </div>
          {folders.items.length === 0 && <p className="muted">No folders in this location.</p>}
          <Pagination page={folderPage} count={folders.totalPages} change={setFolderPage} />
          <div className="section-heading">
            <h2>Files</h2>
            <span className="muted">{files.totalItems}</span>
          </div>
          {files.items.length === 0 ? (
            <div className="empty-state">
              <span className="file-icon" aria-hidden="true" />
              <h3>No files yet</h3>
              <p>Upload a file to this location to get started.</p>
            </div>
          ) : (
            <div className="table-wrap">
              <table className="file-table">
                <thead>
                  <tr>
                    <th>Name</th>
                    <th>Size</th>
                    <th>Updated</th>
                    <th>Actions</th>
                  </tr>
                </thead>
                <tbody>
                  {files.items.map((file) => (
                    <tr key={file.id}>
                      <td>
                        <a className="file-name" href={`/api/v1/files/${file.id}/download`}>
                          <span className="file-icon" aria-hidden="true" />
                          {file.name}
                        </a>
                      </td>
                      <td>
                        {new Intl.NumberFormat(undefined, {
                          style: 'unit',
                          unit: 'byte',
                          notation: 'compact',
                          maximumFractionDigits: 1,
                        }).format(file.sizeBytes)}
                      </td>
                      <td>{new Date(file.updatedAt).toLocaleDateString()}</td>
                      <td>{itemActions({ kind: 'file', entry: file })}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          <Pagination page={filePage} count={files.totalPages} change={setFilePage} />
        </>
      )}
      {action && (
        <Modal
          title={
            action.type === 'create'
              ? 'New folder'
              : `${action.type[0].toUpperCase() + action.type.slice(1)} ${action.item.entry.name}`
          }
          busy={busy}
          close={() => setAction(null)}
        >
          {actionError && (
            <p className="alert" role="alert">
              {actionError}
            </p>
          )}
          {action.type === 'move' ? (
            <div aria-busy={busy}>
              {busy ? (
                <p role="status">Moving…</p>
              ) : (
                <DestinationPicker item={action.item} select={(id) => void perform(id)} />
              )}
            </div>
          ) : (
            <form
              onSubmit={(event: FormEvent) => {
                event.preventDefault()
                void perform()
              }}
            >
              {action.type === 'delete' ? (
                <p>
                  Permanently delete “{action.item.entry.name}”? This action cannot be undone.
                  {action.item.kind === 'folder' && ' The folder must be empty.'}
                </p>
              ) : (
                <label className="form-field">
                  Name
                  <input
                    autoFocus
                    required
                    maxLength={510}
                    value={name}
                    onChange={(event) => setName(event.target.value)}
                  />
                </label>
              )}
              <div className="actions">
                <button type="button" disabled={busy} onClick={() => setAction(null)}>
                  Cancel
                </button>
                <button
                  className={action.type === 'delete' ? 'danger' : 'primary'}
                  disabled={busy || (action.type !== 'delete' && !name.trim())}
                >
                  {busy ? 'Saving…' : action.type === 'delete' ? 'Delete permanently' : 'Save'}
                </button>
              </div>
            </form>
          )}
        </Modal>
      )}
    </section>
  )
}
