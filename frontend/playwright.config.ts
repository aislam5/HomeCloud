import { randomUUID } from 'node:crypto'
import { defineConfig, devices } from '@playwright/test'

process.env.HOMECLOUD_E2E_ADMIN_PASSWORD ??= 'E2E-' + randomUUID()

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 45_000,
  expect: { timeout: 10_000 },
  reporter: [['list'], ['html', { open: 'never' }]],
  outputDir: 'test-results',
  use: {
    baseURL: 'http://127.0.0.1:15173',
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
  },
  projects: [
    { name: 'desktop-chromium', use: { ...devices['Desktop Chrome'] } },
    {
      name: 'mobile-chromium',
      use: { ...devices['Pixel 7'], viewport: { width: 390, height: 844 } },
    },
  ],
  webServer: [
    {
      command: 'node e2e/start-backend.mjs',
      // A successful startup also proves these parent overrides cannot redirect the fixture.
      env: {
        SPRING_DATASOURCE_URL: 'jdbc:postgresql://127.0.0.1:1/must_not_be_used',
        SPRING_APPLICATION_JSON:
          '{"spring":{"datasource":{"url":"jdbc:postgresql://127.0.0.1:1/must_not_be_used"}}}',
        JAVA_TOOL_OPTIONS: '-Dspring.datasource.url=jdbc:postgresql://127.0.0.1:1/must_not_be_used',
      },
      url: 'http://127.0.0.1:18080/api/v1/health',
      reuseExistingServer: false,
      timeout: 120_000,
    },
    {
      command: 'npm run dev -- --host 127.0.0.1 --port 15173 --strictPort --bypass-lock',
      url: 'http://127.0.0.1:15173',
      env: { HOMECLOUD_API_TARGET: 'http://127.0.0.1:18080', HOMECLOUD_E2E: 'true' },
      reuseExistingServer: false,
      timeout: 60_000,
    },
  ],
})
