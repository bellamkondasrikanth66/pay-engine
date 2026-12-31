import { defineConfig, devices } from '@playwright/test';

// The fake gateway calculates days in the time zone that the browser uses.
process.env.TZ = 'America/Chicago';

/** Tests the production build with a fake gateway. No backend is needed and none is changed. */
export default defineConfig({
  testDir: './e2e',
  // The pictures for the documentation are only made on request, because they are committed.
  testIgnore: process.env.SCREENSHOTS ? 'backend/**' : ['backend/**', 'screenshots.spec.ts'],
  tsconfig: './tsconfig.node.json',
  fullyParallel: true,
  workers: 2,
  forbidOnly: Boolean(process.env.CI),
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: 'http://localhost:5173',
    timezoneId: 'America/Chicago',
    locale: 'en-US',
    trace: 'retain-on-failure',
  },
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    { name: 'firefox', use: { ...devices['Desktop Firefox'], viewport: { width: 1440, height: 900 } } },
  ],
  webServer: {
    command: 'npm run build && npm run preview',
    // Nothing listens there. A request that no test answers must never reach a real gateway.
    env: { API_GATEWAY_URL: 'http://localhost:9' },
    url: 'http://localhost:5173',
    reuseExistingServer: false,
  },
});
