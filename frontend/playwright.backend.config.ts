import { defineConfig, devices } from '@playwright/test';

/**
 * Tests the production build with real services. These tests make permanent payments, so they need
 * an environment of their own, and refuse the port of the development environment.
 *
 * E2E_DEPLOYMENT_URL is the address of containers that already deliver the page, see
 * docs/deployment/testing.md. Their certificate is known to nobody.
 */
const deployment = process.env.E2E_DEPLOYMENT_URL;
const gateway = process.env.E2E_GATEWAY_URL;
if (!deployment && (!gateway || new URL(gateway).port === '8080')) {
  throw new Error(
    'Set E2E_GATEWAY_URL to the gateway of a separate environment. See docs/frontend/testing.md.',
  );
}

export default defineConfig({
  testDir: './e2e/backend',
  // The pictures in the documentation are only renewed when somebody asks for it.
  testMatch: process.env.SCREENSHOTS ? 'screenshots.spec.ts' : undefined,
  testIgnore: process.env.SCREENSHOTS ? undefined : 'screenshots.spec.ts',
  tsconfig: './tsconfig.node.json',
  workers: 1,
  reporter: process.env.CI ? [['list'], ['junit']] : 'list',
  use: {
    ...devices['Desktop Chrome'],
    baseURL: deployment ?? 'http://localhost:5173',
    ignoreHTTPSErrors: Boolean(deployment),
    trace: 'retain-on-failure',
  },
  webServer: deployment
    ? undefined
    : {
        command: 'npx vite build --outDir dist-e2e && npx vite preview --outDir dist-e2e',
        env: { API_GATEWAY_URL: gateway ?? '' },
        url: 'http://localhost:5173',
        reuseExistingServer: false,
      },
});
