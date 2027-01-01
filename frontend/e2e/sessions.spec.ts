import { AxeBuilder } from '@axe-core/playwright';
import type { Locator, Page } from '@playwright/test';

import { FakeGateway } from '../src/test/gateway/fakeGateway';
import { NOW } from '../src/test/gateway/data';
import { open } from './support/pages';
import { expect, test, useFakeGateway } from './support/test';

const welcome = (page: Page) => page.getByRole('heading', { level: 1, name: 'Explore PayEngine' });
const dashboard = (page: Page) => page.getByRole('heading', { level: 1, name: 'Overview' });

async function choose(page: Page, item: string) {
  await page.getByRole('button', { name: /Sandbox/ }).click();
  await page.getByRole('menuitem', { name: item }).click();
}

async function check(page: Page, name: string, part = 'html') {
  const { violations } = await new AxeBuilder({ page })
    .include(part)
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa', 'best-practice'])
    .analyze();
  const found = violations.map(({ id, nodes }) => `${id}: ${nodes.map(({ html }) => html).join(' | ')}`);
  expect(found, name).toEqual([]);
}

test('a visitor launches, resets and leaves a demo with the keyboard alone', async ({ page, gateway }) => {
  gateway.sessions.current = null;
  gateway.sessions.stages = ['REGISTRATION', 'ACCOUNTS', 'BALANCES'];
  await page.goto('/');
  const launch = page.getByRole('button', { name: 'Launch Interactive Demo' });
  await launch.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Preparing your sandbox' })).toBeVisible();
  await expect(dashboard(page)).toBeVisible();

  const menu = page.getByRole('button', { name: /Sandbox/ });
  await menu.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('menuitem', { name: 'Reset Demo' })).toBeFocused();
  await page.keyboard.press('Enter');
  const dialog = page.getByRole('alertdialog', { name: 'Reset the demo?' });
  await expect(dialog.getByRole('button', { name: 'Cancel' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toHaveCount(0);
  await expect(menu).toBeFocused();
  expect(gateway.sessions.current).toMatchObject({ generation: 1 });

  await page.keyboard.press('Enter');
  await page.keyboard.press('Enter');
  await dialog.getByRole('button', { name: 'Reset Demo' }).focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Preparing your sandbox' })).toBeVisible();
  await expect(dashboard(page)).toBeVisible();
  expect(gateway.sessions.current).toMatchObject({ generation: 2 });

  await choose(page, 'Exit Demo');
  await expect(welcome(page)).toBeVisible();
  // The way back does not lead into the demo.
  await page.goto('/payments');
  await expect(welcome(page)).toBeVisible();
  await expect(page).toHaveURL('/');
});

test('all tabs leave the demo together and show a new workspace together', async ({
  context,
  page,
  gateway,
}) => {
  const other = await context.newPage();
  await other.clock.setFixedTime(NOW);
  await open(page, '/');
  await open(other, `/payments/${gateway.payments[0]!.id}`);

  await choose(page, 'Reset Demo');
  await page.getByRole('alertdialog').getByRole('button', { name: 'Reset Demo' }).click();
  await expect(dashboard(other)).toBeVisible();
  await expect(other).toHaveURL('/');

  await choose(other, 'Exit Demo');
  await expect(welcome(other)).toBeVisible();
  await expect(welcome(page)).toBeVisible();
  await expect(page.getByText('You have left the demo.')).toBeVisible();
});

test('two visitors do not notice each other', async ({ browser, page, gateway }) => {
  const elsewhere = await browser.newContext();
  const visitor = await elsewhere.newPage();
  await visitor.clock.setFixedTime(NOW);
  const other = new FakeGateway();
  await useFakeGateway(elsewhere, other);
  await open(page, '/');
  await open(visitor, '/');

  await choose(page, 'Exit Demo');
  await expect(welcome(page)).toBeVisible();
  await expect(dashboard(visitor)).toBeVisible();
  expect(gateway.sessions.current).toBeNull();
  expect(other.sessions.current).not.toBeNull();
  await elsewhere.close();
});

test('the end of a session is announced, can be put off, and leads to the welcome page', async ({
  page,
  gateway,
}) => {
  const session = gateway.sessions.current!;
  session.expiresAt = Date.now() + 100_000;
  await open(page, '/accounts');
  const warning = page.getByRole('alertdialog', { name: 'Are you still there?' });
  await expect(warning.getByRole('timer')).toHaveText(/^1:[34]\d$/);
  await warning.getByRole('button', { name: 'Continue Demo' }).click();
  await expect(warning).toHaveCount(0);

  gateway.sessions.expire();
  await page.clock.setFixedTime(new Date(NOW.getTime() + 31 * 60_000));
  await expect(welcome(page)).toBeVisible();
  await expect(page.getByText('Your demo has ended.')).toBeVisible();
});

test('nothing in the browser gives access to the demo', async ({ page, context }) => {
  await open(page, '/');
  const stored = await page.evaluate(() => JSON.stringify([{ ...localStorage }, { ...sessionStorage }]));
  expect(stored).not.toContain('csrf');
  expect(await context.cookies()).toEqual([]);
});

for (const colorScheme of ['light', 'dark'] as const) {
  test(`everything about sessions is accessible in the ${colorScheme} theme`, async ({ page, gateway }) => {
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' });
    gateway.sessions.current = null;
    await page.goto('/');
    await expect(welcome(page)).toBeVisible();
    await check(page, 'welcome');
    await page.getByRole('button', { name: /^Enlarge the picture/ }).click();
    await expect(page.getByRole('dialog')).toBeVisible();
    await check(page, 'enlarged picture', '[role=dialog]');
    await page.keyboard.press('Escape');

    gateway.sessions.stages = Array<string>(1000).fill('BALANCES');
    await page.getByRole('button', { name: 'Launch Interactive Demo' }).click();
    await expect(
      page.getByRole('listitem').filter({ hasText: 'Initializing virtual balances' }),
    ).toBeVisible();
    await check(page, 'preparation');

    gateway.sessions.start('READY');
    await open(page, '/');
    await page.getByRole('button', { name: /Sandbox/ }).click();
    await expect(page.getByRole('menu')).toBeVisible();
    // An open menu hides the rest of the page from screen readers on purpose.
    await check(page, 'menu', '[role=menu]');
    await page.getByRole('menuitem', { name: 'Reset Demo' }).click();
    await expect(page.getByRole('alertdialog')).toBeVisible();
    await check(page, 'reset');

    gateway.sessions.current!.expiresAt = Date.now() + 100_000;
    await page.goto('/');
    await expect(page.getByRole('alertdialog')).toBeVisible();
    await check(page, 'warning');
  });
}

for (const width of [1920, 1440, 1280, 1024, 768, 390, 320]) {
  test(`the welcome page fits into ${width} pixels`, async ({ page, gateway }) => {
    gateway.sessions.current = null;
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.setViewportSize({ width, height: 800 });
    await page.goto('/');
    await expect(welcome(page)).toBeVisible();
    await expect(page.getByRole('button', { name: 'Launch Interactive Demo' })).toBeInViewport({ ratio: 1 });
    expect(await overflow(page)).toBeLessThanOrEqual(0);

    const image = page.getByRole('img', { name: /^The PayEngine dashboard/ });
    const natural = await size(image);
    const picture = await box(image);
    const text = await box(welcome(page).locator('..'));
    const features = await box(page.getByRole('list').filter({ hasText: 'Double-Entry Ledger' }));

    // The picture is complete: not stretched, not cut off by anything around it.
    expect(picture.width / picture.height).toBeCloseTo(natural.width / natural.height, 2);
    expect(await cutOffBy(image)).toEqual([]);

    // The content has the same margin on both sides, and the picture ends where the content ends. The page keeps room
    // for a scrollbar, which has a width on Linux and Windows.
    const right = picture.x + picture.width;
    const available = (await box(page.locator('body'))).width;
    expect(width - available).toBeLessThanOrEqual(17);
    expect(text.x).toBeCloseTo(available - right, 0);
    expect(features.x).toBeCloseTo(text.x, 0);
    expect(features.x + features.width).toBeCloseTo(right, 0);
    expect(features.y).toBeGreaterThan(picture.y + picture.height);

    if (width >= 1024) {
      expect(text.width / (text.width + picture.width)).toBeCloseTo(0.35, 2);
      expect(picture.x).toBeGreaterThan(text.x + text.width);
    } else {
      expect(picture.y).toBeGreaterThan(text.y + text.height);
      expect(picture.width).toBeCloseTo(text.width, 0);
    }
  });
}

for (const [width, height] of [
  [1440, 900],
  [768, 1024],
  [390, 844],
] as const) {
  test(`the picture of the dashboard opens larger at ${width} pixels`, async ({ page, gateway }) => {
    gateway.sessions.current = null;
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.setViewportSize({ width, height });
    await page.goto('/');
    const enlarge = page.getByRole('button', { name: /^Enlarge the picture/ });
    const small = await box(enlarge.getByRole('img'));
    const dialog = page.getByRole('dialog', { name: 'Dashboard preview' });
    const close = dialog.getByRole('button', { name: 'Close' });

    await enlarge.click();
    await expect(dialog).toBeInViewport({ ratio: 1 });
    await expect(close).toBeInViewport({ ratio: 1 });
    const image = dialog.getByRole('img');
    const natural = await size(image);
    const large = await box(image);
    expect(large.width).toBeGreaterThan(small.width * 1.05);
    expect(large.width / large.height).toBeCloseTo(natural.width / natural.height, 2);
    expect(await overflow(page)).toBeLessThanOrEqual(0);

    // All of it can be reached, down to the corner at the end.
    const frame = await box(dialog);
    await dialog.getByRole('region').evaluate((region) => region.scrollTo(10_000, 10_000));
    const end = await box(image);
    expect(end.x + end.width).toBeLessThanOrEqual(frame.x + frame.width);
    expect(end.y + end.height).toBeLessThanOrEqual(frame.y + frame.height);
    await close.click();
    await expect(dialog).toBeHidden();

    await enlarge.focus();
    await page.keyboard.press('Enter');
    await expect(dialog).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(dialog).toBeHidden();
    await expect(enlarge).toBeFocused();
  });
}

test('the picture of the dashboard follows the theme', async ({ page, gateway }) => {
  gateway.sessions.current = null;
  await page.emulateMedia({ colorScheme: 'light' });
  await page.goto('/');
  const image = page.getByRole('img', { name: /^The PayEngine dashboard/ });
  await expect(image).toHaveAttribute('src', /dashboard-light/);
  await page.getByRole('switch', { name: 'Dark theme' }).click();
  await expect(image).toHaveAttribute('src', /dashboard-dark/);
  await page.getByRole('button', { name: /^Enlarge the picture/ }).click();
  await expect(page.getByRole('dialog').getByRole('img')).toHaveAttribute('src', /dashboard-dark/);
});

const overflow = (page: Page) =>
  page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);

async function box(locator: Locator) {
  const found = await locator.boundingBox();
  expect(found).not.toBeNull();
  return found!;
}

/** The size of a picture's file, once it is loaded. */
const size = (image: Locator) =>
  image.evaluate(async (element: HTMLImageElement) => {
    await element.decode();
    return { width: element.naturalWidth, height: element.naturalHeight };
  });

/** The elements around a picture that hide a part of it. */
const cutOffBy = (image: Locator) =>
  image.evaluate((element) => {
    const picture = element.getBoundingClientRect();
    const found: string[] = [];
    for (let parent = element.parentElement; parent; parent = parent.parentElement) {
      const { left, right, top, bottom } = parent.getBoundingClientRect();
      const inside =
        picture.left >= left - 1 &&
        picture.right <= right + 1 &&
        picture.top >= top - 1 &&
        picture.bottom <= bottom + 1;
      if (!inside && getComputedStyle(parent).overflow !== 'visible') {
        found.push(parent.outerHTML.slice(0, 80));
      }
    }
    return found;
  });
