import { spawn, spawnSync } from 'node:child_process'
import { closeSync, existsSync, mkdirSync, mkdtempSync, openSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const url = process.env.HOMECLOUD_E2E_DB_URL ?? ''
const match = /^jdbc:postgresql:\/\/127\.0\.0\.1:([0-9]{1,5})\/homecloud_e2e$/.exec(url)
const password = process.env.HOMECLOUD_E2E_DB_PASSWORD
const adminPassword = process.env.HOMECLOUD_E2E_ADMIN_PASSWORD
// Parent Spring, JVM and libpq settings must never redirect an isolated test run.
const platformKeys = new Set([
  'path',
  'systemroot',
  'windir',
  'comspec',
  'pathext',
  'temp',
  'tmp',
  'tmpdir',
  'home',
  'userprofile',
  'appdata',
  'localappdata',
  'java_home',
  'lang',
  'lc_all',
  'tz',
  'user',
  'username',
])
const platformEnv = Object.fromEntries(
  Object.entries(process.env).filter(([key]) => platformKeys.has(key.toLowerCase())),
)
if (
  !match ||
  Number(match[1]) > 65535 ||
  Number(match[1]) === 0 ||
  process.env.HOMECLOUD_E2E_DB_USER !== 'homecloud_e2e' ||
  !password ||
  !adminPassword
) {
  throw new Error(
    'Set dedicated loopback homecloud_e2e database settings and the E2E administrator password.',
  )
}

const check = spawnSync(
  'psql',
  [
    '-X',
    '-A',
    '-t',
    '-v',
    'ON_ERROR_STOP=1',
    '-h',
    '127.0.0.1',
    '-p',
    match[1],
    '-U',
    'homecloud_e2e',
    '-d',
    'homecloud_e2e',
    '-c',
    `
  SELECT current_database(), current_user,
    (SELECT datdba = current_user::regrole FROM pg_database WHERE datname = current_database()),
    (SELECT NOT rolsuper AND NOT rolcreatedb AND NOT rolcreaterole FROM pg_roles WHERE rolname = current_user),
    (SELECT count(*) FROM pg_class c
  JOIN pg_namespace n ON n.oid = c.relnamespace
  WHERE n.nspname <> 'information_schema' AND left(n.nspname, 3) <> 'pg_')
`,
  ],
  { encoding: 'utf8', env: { ...platformEnv, PGPASSWORD: password }, windowsHide: true },
)
if (check.status !== 0 || check.stdout.trim() !== 'homecloud_e2e|homecloud_e2e|t|t|0') {
  throw new Error(
    'E2E startup requires psql and a fresh, empty homecloud_e2e database owned by homecloud_e2e.',
  )
}

const backend = fileURLToPath(new URL('../../backend/', import.meta.url))
const jar = join(backend, 'target', 'homecloud-0.1.0-SNAPSHOT.jar')
if (!existsSync(jar))
  throw new Error('Package the backend with ./mvnw -B verify before running E2E tests.')
const storage = mkdtempSync(join(tmpdir(), 'homecloud-e2e-storage-'))
const log = fileURLToPath(new URL('../e2e-artifacts/backend.log', import.meta.url))
mkdirSync(dirname(log), { recursive: true })
const output = openSync(log, 'w')
const child = spawn(
  'java',
  [
    '-jar',
    jar,
    '--server.address=127.0.0.1',
    '--server.port=18080',
    '--spring.profiles.active=local-dev',
    '--spring.config.location=classpath:/application.properties',
  ],
  {
    cwd: backend,
    env: {
      ...platformEnv,
      HOMECLOUD_DB_URL: url,
      HOMECLOUD_DB_USER: 'homecloud_e2e',
      HOMECLOUD_DB_PASSWORD: password,
      HOMECLOUD_STORAGE_ROOT: storage,
      HOMECLOUD_ADMIN_USERNAME: 'e2e-admin',
      HOMECLOUD_ADMIN_EMAIL: 'e2e-admin@example.invalid',
      HOMECLOUD_ADMIN_PASSWORD: adminPassword,
    },
    stdio: ['ignore', output, output],
    windowsHide: true,
  },
)
closeSync(output)
console.log('E2E backend log: ' + log)
console.log('E2E private storage: ' + storage)
child.on('error', () => {
  console.error('Could not start the Java E2E backend.')
  process.exitCode = 1
})
child.on('exit', (code) => {
  process.exitCode = code ?? 1
})
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => {
    child.kill()
    process.exitCode = 0
  })
}
process.on('exit', () => {
  if (child.exitCode === null) child.kill()
})
