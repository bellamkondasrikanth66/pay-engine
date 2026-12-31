import { type Page, test as base } from '@playwright/test';

import { NOW } from '../../src/test/gateway/data';
import { FakeGateway, toJson } from '../../src/test/gateway/fakeGateway';

export const GATEWAY = 'http://localhost:8080';

const CORS = {
  'Access-Control-Allow-Origin': 'http://localhost:5173',
  'Access-Control-Allow-Methods': 'GET,POST,PATCH',
  'Access-Control-Allow-Headers': 'Accept, Content-Type, Idempotency-Key, X-Correlation-Id',
  'Access-Control-Expose-Headers': 'Location, Retry-After, Idempotent-Replayed, X-Correlation-Id',
};

/** Answers everything that the page sends to the gateway. Nothing leaves the browser. */
export async function useFakeGateway(page: Page, gateway: FakeGateway) {
  await page.route(`${GATEWAY}/**`, async (route) => {
    const request = route.request();
    if (request.method() === 'OPTIONS') {
      return route.fulfill({ status: 204, headers: CORS });
    }
    const url = new URL(request.url());
    const answer = await gateway.handle({
      method: request.method(),
      path: url.pathname,
      query: url.searchParams,
      headers: request.headers(),
      body: (request.postDataJSON() ?? {}) as Record<string, string>,
    });
    if (answer === 'no-answer') {
      return route.abort('connectionreset');
    }
    return route.fulfill({
      status: answer.status,
      headers: { 'Content-Type': 'application/json', ...CORS, ...answer.headers },
      body: toJson(answer.body ?? null),
    });
  });
}

/** Each test has a gateway of its own, and it is always the afternoon of December 30. */
export const test = base.extend<{ gateway: FakeGateway }>({
  gateway: [
    async ({ page }, use) => {
      const gateway = new FakeGateway();
      await page.clock.setFixedTime(NOW);
      await useFakeGateway(page, gateway);
      await use(gateway);
    },
    { auto: true },
  ],
});

export { expect } from '@playwright/test';
