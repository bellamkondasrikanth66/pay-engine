import { defineConfig, devices } from '@playwright/test';

/**
 * Tests the production build with real services. These tests make permanent payments, so they need
 * an environment of their own, and refuse the port of the development environment.
 */
const gateway = process.env.E2E_GATEWAY_URL;
if (!gateway || new URL(gateway).port === '8080') {
  throw new Error(
    'Set E2E_GATEWAY_URL to the gateway of a separate environment. See docs/frontend/testing.md.',
  );
}

export default defineConfig({
  testDir: './e2e/backend',
  tsconfig: './tsconfig.node.json',
  workers: 1,
  reporter: 'list',
  use: { ...devices['Desktop Chrome'], baseURL: 'http://localhost:5173', trace: 'retain-on-failure' },
  webServer: {
    command: 'npx vite build --outDir dist-e2e && npx vite preview --outDir dist-e2e',
    env: { VITE_API_BASE_URL: gateway },
    url: 'http://localhost:5173',
    reuseExistingServer: false,
  },
});
