import { defineConfig, devices } from '@playwright/test';

/**
 * End-to-end tests against a running stack: `docker compose up -d --build`, then `npm run e2e`.
 * They drive the real services through the frontend's Nginx, so nothing is mocked.
 *
 * E2E_BASE_URL     the application (default http://localhost:8000)
 * E2E_ADMIN_EMAIL  an administrator, IDENTITY_ADMIN_EMAIL in .env
 * E2E_ADMIN_PASSWORD
 * E2E_CHANNEL      a locally installed browser to use instead of Playwright's Chromium, such as "chrome"
 */
export default defineConfig({
  testDir: './e2e',
  // The journey depends on the saga, whose steps travel through Kafka.
  timeout: 180_000,
  expect: { timeout: 30_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  forbidOnly: !!process.env.CI,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'http://localhost:8000',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'], channel: process.env.E2E_CHANNEL || undefined },
    },
  ],
});
