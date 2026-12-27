export function formatBytes(bytes: number): string {
  if (bytes === 0) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB', 'PB', 'EB']
  const index = Math.min(
    Math.floor(Math.log(Math.max(bytes, 1)) / Math.log(1000)),
    units.length - 1,
  )
  return `${new Intl.NumberFormat(undefined, { maximumFractionDigits: index === 0 ? 0 : 1 }).format(bytes / 1000 ** index)} ${units[index]}`
}

export function formatDate(value: string): string {
  return new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' }).format(
    new Date(value),
  )
}

export function activityLabel(action: string): string {
  const labels: Record<string, string> = {
    FILE_UPLOADED: 'Uploaded a file',
    FILE_RENAMED: 'Renamed a file',
    FILE_MOVED: 'Moved a file',
    FILE_DELETED: 'Deleted a file',
    FOLDER_CREATED: 'Created a folder',
    FOLDER_RENAMED: 'Renamed a folder',
    FOLDER_MOVED: 'Moved a folder',
    FOLDER_DELETED: 'Deleted a folder',
    USER_ACTIVATED: 'Activated an account',
    USER_DEACTIVATED: 'Deactivated an account',
    QUOTA_UPDATED: 'Updated a storage quota',
  }
  return labels[action] ?? 'Account activity'
}
