// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { FileBrowser } from './FileBrowser'

const client = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), patch: vi.fn(), delete: vi.fn() }))
vi.mock('../api/client', () => ({ api: client, errorMessage: (failure: Error) => failure.message }))
const folder = {
  id: 'folder-one',
  name: 'Documents',
  parentId: null,
  createdAt: '2026-01-01',
  updatedAt: '2026-01-01',
}
const file = {
  id: 'file-one',
  name: 'notes.txt',
  folderId: null,
  sizeBytes: 4,
  mimeType: 'text/plain',
  createdAt: '2026-01-01',
  updatedAt: '2026-01-01',
}
const page = (items: unknown[]) => ({
  items,
  page: 0,
  size: 20,
  totalItems: items.length,
  totalPages: items.length ? 1 : 0,
})

beforeEach(() => {
  vi.resetAllMocks()
  HTMLDialogElement.prototype.showModal = function () {
    this.setAttribute('open', '')
  }
  HTMLDialogElement.prototype.close = function () {
    this.removeAttribute('open')
  }
  client.get.mockImplementation((path: string) =>
    Promise.resolve(page(path.startsWith('/folders') ? [folder] : [file])),
  )
  client.post.mockResolvedValue({})
  client.patch.mockResolvedValue({})
  client.delete.mockResolvedValue(undefined)
})
afterEach(cleanup)

describe('FileBrowser', () => {
  it('loads files and folders and navigates into a folder', async () => {
    render(<FileBrowser onChanged={vi.fn()} />)
    await screen.findByText('notes.txt')
    expect(screen.getByRole('link', { name: 'notes.txt' }).getAttribute('href')).toBe(
      '/api/v1/files/file-one/download',
    )
    fireEvent.click(screen.getByRole('button', { name: 'Documents' }))
    await waitFor(() =>
      expect(client.get).toHaveBeenCalledWith(
        '/files?page=0&size=20&folderId=folder-one',
        expect.any(AbortSignal),
      ),
    )
  })

  it('creates a folder and refreshes after success', async () => {
    const changed = vi.fn()
    render(<FileBrowser onChanged={changed} />)
    await screen.findByText('notes.txt')
    fireEvent.click(screen.getByRole('button', { name: 'New folder' }))
    fireEvent.change(screen.getByRole('textbox', { name: 'Name' }), { target: { value: 'Photos' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save' }))
    await waitFor(() =>
      expect(client.post).toHaveBeenCalledWith('/folders', { name: 'Photos', parentId: null }),
    )
    await waitFor(() => expect(changed).toHaveBeenCalled())
  })

  it('appends folderId before the file during upload', async () => {
    render(<FileBrowser onChanged={vi.fn()} />)
    await screen.findByText('notes.txt')
    fireEvent.click(screen.getByRole('button', { name: 'Documents' }))
    await waitFor(() =>
      expect(client.get).toHaveBeenCalledWith(
        '/files?page=0&size=20&folderId=folder-one',
        expect.any(AbortSignal),
      ),
    )
    await screen.findByText('notes.txt')
    fireEvent.change(screen.getByLabelText('Upload files', { selector: 'input' }), {
      target: { files: [new File(['hello'], 'hello.txt')] },
    })
    await waitFor(() => expect(client.post).toHaveBeenCalled())
    const body = client.post.mock.calls[0][1] as FormData
    expect(Array.from(body.keys())).toEqual(['folderId', 'file'])
    expect(body.get('folderId')).toBe('folder-one')
    await screen.findByText('1 file uploaded.')
  })

  it('requires confirmation before permanently deleting a file', async () => {
    render(<FileBrowser onChanged={vi.fn()} />)
    await screen.findByText('notes.txt')
    fireEvent.click(screen.getByRole('button', { name: 'Delete notes.txt' }))
    expect(client.delete).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'Delete permanently' }))
    await waitFor(() => expect(client.delete).toHaveBeenCalledWith('/files/file-one'))
  })

  it('shows a load failure and allows retry', async () => {
    client.get.mockRejectedValueOnce(new Error('Connection unavailable'))
    render(<FileBrowser onChanged={vi.fn()} />)
    await screen.findByRole('alert')
    expect(screen.getByText('Connection unavailable')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }))
    await screen.findByText('notes.txt')
  })
})
