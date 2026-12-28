import { randomUUID } from 'node:crypto'
import { expect, test, type Page } from '@playwright/test'

const password = 'Local-e2e-user-password-2026!'
const accountName = () => `e2e-${randomUUID()}`

async function signIn(page: Page, username: string, secret = password) {
  await page.getByLabel('Username', { exact: true }).fill(username)
  await page.getByLabel('Password', { exact: true }).fill(secret)
  await page.getByRole('button', { name: 'Sign in', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'My files', exact: true })).toBeVisible()
}

async function register(page: Page) {
  const username = accountName()
  await page.goto('/')
  await page.getByRole('button', { name: 'Create an account', exact: true }).click()
  await page.getByLabel('Username', { exact: true }).fill(username)
  await page.getByLabel('Email', { exact: true }).fill(`${username}@example.invalid`)
  await page.getByLabel('Password', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Create account', exact: true }).click()
  await expect(page.getByText('Your account is ready. Sign in to get started.')).toBeVisible()
  await signIn(page, username)
  return username
}

async function createFolder(page: Page, name: string) {
  await page.getByRole('button', { name: 'New folder', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: 'New folder', exact: true })
  await dialog.getByLabel('Name', { exact: true }).fill(name)
  await dialog.getByRole('button', { name: 'Save', exact: true }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page.getByRole('button', { name, exact: true })).toBeVisible()
}

test('registers, preserves file bytes through its lifecycle, and signs out', async ({
  page,
}, info) => {
  await register(page)
  await page.reload()
  await expect(page.getByRole('heading', { name: 'My files', exact: true })).toBeVisible()
  const folderName = 'Documents ' + 'a'.repeat(80)
  await createFolder(page, folderName)
  await page.getByRole('button', { name: folderName, exact: true }).click()
  await expect(
    page
      .getByRole('navigation', { name: 'Current folder' })
      .getByRole('button', { name: folderName }),
  ).toBeVisible()

  const bytes = Buffer.from([0, 1, 2, 13, 10, 255])
  await page
    .getByLabel('Upload files', { exact: true })
    .setInputFiles({ name: 'binary.dat', mimeType: 'application/octet-stream', buffer: bytes })
  const file = page.getByRole('link', { name: 'binary.dat', exact: true })
  await expect(file).toBeVisible()
  const downloadEvent = page.waitForEvent('download')
  await file.click()
  const download = await downloadEvent
  const stream = await download.createReadStream()
  const chunks: Buffer[] = []
  for await (const chunk of stream) chunks.push(Buffer.from(chunk))
  expect(Buffer.concat(chunks)).toEqual(bytes)

  await page.getByRole('button', { name: 'Rename binary.dat', exact: true }).click()
  const rename = page.getByRole('dialog', { name: 'Rename binary.dat', exact: true })
  await rename.getByLabel('Name', { exact: true }).fill('renamed.dat')
  await rename.getByRole('button', { name: 'Save', exact: true }).click()
  await expect(page.getByRole('link', { name: 'renamed.dat', exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Move renamed.dat', exact: true }).click()
  await page
    .getByRole('dialog', { name: 'Move renamed.dat', exact: true })
    .getByRole('button', { name: 'Move here', exact: true })
    .click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await page
    .getByRole('navigation', { name: 'Current folder' })
    .getByRole('button', { name: 'My files', exact: true })
    .click()
  await expect(page.getByRole('link', { name: 'renamed.dat', exact: true })).toBeVisible()
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1),
  ).toBe(true)
  await page.screenshot({ path: info.outputPath('file-browser.png'), fullPage: true })

  await page.getByRole('button', { name: 'Delete renamed.dat', exact: true }).click()
  const deletion = page.getByRole('dialog', { name: 'Delete renamed.dat', exact: true })
  await expect(deletion.getByText(/Permanently delete/)).toBeVisible()
  await deletion.getByRole('button', { name: 'Cancel', exact: true }).click()
  await expect(page.getByRole('link', { name: 'renamed.dat', exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Delete renamed.dat', exact: true }).click()
  await page
    .getByRole('dialog')
    .getByRole('button', { name: 'Delete permanently', exact: true })
    .click()
  await expect(page.getByRole('link', { name: 'renamed.dat', exact: true })).toHaveCount(0)
  await page.getByRole('button', { name: `Delete ${folderName}`, exact: true }).click()
  await page
    .getByRole('dialog')
    .getByRole('button', { name: 'Delete permanently', exact: true })
    .click()
  await expect(page.getByRole('button', { name: folderName, exact: true })).toHaveCount(0)

  await page.getByRole('link', { name: 'Overview', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Storage used', exact: true })).toBeVisible()
  await page.getByRole('link', { name: 'Skip to content', exact: true }).focus()
  await page.keyboard.press('Enter')
  await expect(page.locator('#main-content')).toBeFocused()
  await page.getByRole('link', { name: 'Activity', exact: true }).click()
  await expect(page.getByText('Uploaded a file', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Sign out', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toBeVisible()
  await page.reload()
  await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toBeVisible()
})

test('enforces CSRF and owner isolation through the real API', async ({
  page,
  browser,
  baseURL,
}) => {
  await register(page)
  const bytes = Buffer.from('private test bytes')
  await page
    .getByLabel('Upload files', { exact: true })
    .setInputFiles({ name: 'private.txt', mimeType: 'text/plain', buffer: bytes })
  const link = page.getByRole('link', { name: 'private.txt', exact: true })
  await expect(link).toBeVisible()
  const download = await link.getAttribute('href')
  expect(download).toBeTruthy()
  const denied = await page.request.post('/api/v1/folders', { data: { name: 'csrf-denied' } })
  expect(denied.status()).toBe(403)
  const other = await browser.newContext({ baseURL })
  try {
    expect((await other.request.get(download!)).status()).toBe(401)
    const token = await (await other.request.get('/api/v1/auth/csrf')).json()
    const username = accountName()
    const headers = { [token.headerName]: token.token }
    expect(
      (
        await other.request.post('/api/v1/auth/register', {
          headers,
          data: { username, email: `${username}@example.invalid`, password },
        })
      ).status(),
    ).toBe(201)
    expect(
      (
        await other.request.post('/api/v1/auth/login', { headers, data: { username, password } })
      ).status(),
    ).toBe(200)
    expect((await other.request.get(download!)).status()).toBe(404)
    expect((await other.request.get(download!.replace('/download', ''))).status()).toBe(404)
    expect((await other.request.get('/api/v1/admin/users')).status()).toBe(403)
  } finally {
    await other.close()
  }
})

test('administrator updates quota and deactivates an existing user session', async ({
  page,
  browser,
  baseURL,
}) => {
  const username = await register(page)
  const userContext = page.context()
  const adminContext = await browser.newContext({ baseURL })
  try {
    const admin = await adminContext.newPage()
    await admin.goto('/')
    const adminPassword = process.env.HOMECLOUD_E2E_ADMIN_PASSWORD
    expect(adminPassword, 'The isolated harness must supply an admin password').toBeTruthy()
    await signIn(admin, 'e2e-admin', adminPassword!)
    await admin.getByRole('link', { name: 'People', exact: true }).click()
    await admin.getByRole('button', { name: `Set quota for ${username}`, exact: true }).click()
    const quota = admin.getByRole('dialog', { name: 'Set storage quota', exact: true })
    await quota.getByLabel('New quota in bytes', { exact: true }).fill('5000')
    await quota.getByRole('button', { name: 'Save quota', exact: true }).click()
    await expect(quota).toHaveCount(0)
    expect((await (await userContext.request.get('/api/v1/storage/usage')).json()).limitBytes).toBe(
      5000,
    )
    await admin.getByRole('button', { name: `Deactivate ${username}`, exact: true }).click()
    await admin
      .getByRole('dialog', { name: 'Deactivate account', exact: true })
      .getByRole('button', { name: 'Confirm', exact: true })
      .click()
    await expect(
      admin.getByRole('button', { name: `Activate ${username}`, exact: true }),
    ).toBeVisible()
    expect((await userContext.request.get('/api/v1/auth/me')).status()).toBe(401)
    await page.reload()
    await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toBeVisible()
    await admin.getByRole('button', { name: `Activate ${username}`, exact: true }).click()
    await admin
      .getByRole('dialog', { name: 'Activate account', exact: true })
      .getByRole('button', { name: 'Confirm', exact: true })
      .click()
    await signIn(page, username)
  } finally {
    await adminContext.close()
  }
})
