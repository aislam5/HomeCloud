export interface User {
  id: string
  username: string
  email: string
  role: 'USER' | 'ADMIN'
}
export interface AdminUser extends User {
  isActive: boolean
  createdAt: string
  updatedAt: string
}
export interface Page<T> {
  items: T[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}
export interface FolderEntry {
  id: string
  name: string
  parentId: string | null
  createdAt: string
  updatedAt: string
}
export interface FileEntry {
  id: string
  name: string
  sizeBytes: number
  mimeType: string
  folderId: string | null
  createdAt: string
  updatedAt: string
}
export interface ActivityEntry {
  id: string
  action: string
  resourceType: string
  resourceId: string | null
  createdAt: string
  details: Record<string, unknown>
}
export interface Summary {
  fileCount: number
  folderCount: number
  usedBytes: number
  limitBytes: number
  recentActivity: ActivityEntry[]
}
