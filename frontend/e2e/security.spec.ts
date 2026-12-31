import { test as base } from '@playwright/test';

import { open } from './support/pages';
import { expect, test, useFakeGateway } from './support/test';
import { FakeGateway } from '../src/test/gateway/fakeGateway';

test('the page cannot be framed or tell others where it was', async ({ page }) => {
  const response = await page.goto('/');
  expect(response?.headers()).toMatchObject({
    'referrer-policy': 'no-referrer',
    'x-content-type-options': 'nosniff',
    'x-frame-options': 'DENY',
  });
});

/** Without the shared fixture, because this one breaks the rules on purpose. */
base('a script that somebody adds to the page does not run', async ({ page }) => {
  await useFakeGateway(page, new FakeGateway());
  await open(page, '/');
  const ran = await page.evaluate(async () => {
    const script = document.createElement('script');
    script.textContent = 'window.injected = true';
    document.body.append(script);
    const refused = await fetch('https://example.com/').then(
      () => false,
      () => true,
    );
    return { script: 'injected' in window, refused };
  });
  expect(ran).toEqual({ script: false, refused: true });
});
