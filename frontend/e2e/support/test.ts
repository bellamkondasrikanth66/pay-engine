import { type BrowserContext, expect, type Page, test as base } from '@playwright/test';

import { NOW } from '../../src/test/gateway/data';
import { FakeGateway, toJson } from '../../src/test/gateway/fakeGateway';

/** Answers everything that the page sends to the gateway. Nothing leaves the browser. */
export async function useFakeGateway(visitor: Page | BrowserContext, gateway: FakeGateway) {
  await visitor.route('**/api/v1/**', async (route) => {
    const request = route.request();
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
      headers: { 'Content-Type': 'application/json', ...answer.headers },
      body: answer.status === 204 ? undefined : toJson(answer.body ?? null),
    });
  });
}

/**
 * Each test has a gateway of its own, and it is always the afternoon of December 30. No test may need
 * anything that the security headers of the page forbid.
 */
export const test = base.extend<{ gateway: FakeGateway }>({
  gateway: [
    async ({ page, context }, use) => {
      const gateway = new FakeGateway();
      gateway.simulations.add('payment-refund');
      const forbidden: string[] = [];
      context.on('console', (message) => {
        if (/Content[- ]Security[- ]Policy/i.test(message.text())) {
          forbidden.push(message.text());
        }
      });
      await page.clock.setFixedTime(NOW);
      await useFakeGateway(context, gateway);
      await use(gateway);
      expect(forbidden).toEqual([]);
    },
    { auto: true },
  ],
});

export { expect };
