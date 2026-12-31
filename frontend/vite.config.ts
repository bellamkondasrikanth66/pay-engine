import { fileURLToPath } from 'node:url';

import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

import { securityHeaders } from './security-headers.config.ts';

/*
 * The browser finds the API at the address of the page, as it does behind the web server of a real
 * deployment. The session cookie of a visitor needs that.
 */
const proxy = { '/api/': { target: process.env.API_GATEWAY_URL ?? 'http://localhost:8080' } };

export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
  },
  build: {
    rolldownOptions: {
      output: {
        // Changes less often than our own code, so browsers can keep it for longer.
        codeSplitting: {
          groups: [{ name: 'react', test: /node_modules\/(react|react-dom|react-router|scheduler)\// }],
        },
      },
    },
  },
  server: { port: 5173, strictPort: true, proxy },
  preview: { port: 5173, strictPort: true, proxy, headers: securityHeaders },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.{ts,tsx}'],
    setupFiles: './src/test/setup.ts',
    restoreMocks: true,
    testTimeout: 15_000,
    // Days and amounts must not depend on the computer that runs the tests.
    env: { TZ: 'America/Chicago' },
  },
});
