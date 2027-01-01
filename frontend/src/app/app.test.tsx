import { act, screen, waitFor, within } from '@testing-library/react';
import axe from 'axe-core';
import { describe, expect, it } from 'vitest';

import { MAIN_NAVIGATION } from '@/app/router/navigation';
import { FakeGateway } from '@/test/gateway/fakeGateway';
import { setMediaQueries } from '@/test/media';
import { renderApp } from '@/test/render';

const isDark = () => document.documentElement.classList.contains('dark');

describe('the theme', () => {
  it('follows the system until the user has chosen one', async () => {
    setMediaQueries({ 'prefers-color-scheme: dark': true });
    const { user, unmount } = renderApp('/notifications');
    const button = await screen.findByRole('switch', { name: 'Dark theme' });
    expect(button).toBeChecked();
    expect(isDark()).toBe(true);
    expect(localStorage.getItem('payengine.theme')).toBeNull();

    await user.click(button);
    expect(button).not.toBeChecked();
    expect(isDark()).toBe(false);
    unmount();

    // The choice outlives a reload, although the system is still dark.
    renderApp('/notifications');
    expect(await screen.findByRole('switch', { name: 'Dark theme' })).not.toBeChecked();
    expect(isDark()).toBe(false);
  });

  it('follows a change in another tab', async () => {
    renderApp('/notifications');
    const button = await screen.findByRole('switch', { name: 'Dark theme' });
    localStorage.setItem('payengine.theme', 'dark');
    act(() => {
      window.dispatchEvent(new StorageEvent('storage', { key: 'payengine.theme' }));
    });
    expect(button).toBeChecked();
  });

  it('ignores a stored value that means nothing', async () => {
    localStorage.setItem('payengine.theme', 'purple');
    renderApp('/notifications');
    expect(await screen.findByRole('switch', { name: 'Dark theme' })).not.toBeChecked();
  });
});

describe('the navigation', () => {
  it('opens directly on the overview and reaches every page', async () => {
    const { user, router } = renderApp('/');
    expect(await screen.findByRole('heading', { level: 1, name: 'Overview' })).toBeVisible();
    for (const { to, label } of MAIN_NAVIGATION) {
      const link = within(screen.getByRole('navigation', { name: 'Main' })).getByRole('link', {
        name: label,
      });
      await user.click(link);
      expect(await screen.findByRole('heading', { level: 1, name: label })).toBeVisible();
      expect(router.state.location.pathname).toBe(to);
      expect(link).toHaveAttribute('aria-current', 'page');
    }
  });

  it('closes the menu of a phone after a choice', async () => {
    const { user } = renderApp('/');
    await user.click(await screen.findByRole('button', { name: 'Open navigation' }));
    const menu = await screen.findByRole('dialog', { name: 'PayEngine' });
    await user.click(within(menu).getByRole('link', { name: 'Fraud Monitor' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Fraud Monitor' })).toBeVisible();
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });

  it('has an answer for an address that does not exist', async () => {
    renderApp('/simulation-lab');
    expect(await screen.findByRole('heading', { level: 1, name: 'Page not found' })).toBeVisible();
  });
});

describe('accessibility', () => {
  const gateway = new FakeGateway();
  const account = gateway.accounts[0]!.id;
  it.each([
    '/',
    '/accounts',
    `/accounts/${account}`,
    '/payments',
    `/payments/${gateway.payments[0]!.id}`,
    `/ledger?account=${account}`,
    '/fraud',
    '/reconciliation',
    '/simulations',
    '/simulations/payment-refund',
    '/notifications',
  ])('finds no fault on %s', async (path) => {
    const { container, queryClient } = renderApp(path);
    await screen.findByRole('heading', { level: 1 });
    await waitFor(() => expect(queryClient.isFetching()).toBe(0));
    // jsdom has no layout and no colours. The browser tests check the contrast.
    const { violations } = await axe.run(container, { rules: { 'color-contrast': { enabled: false } } });
    expect(violations.map(({ id, nodes }) => `${id}: ${nodes[0]?.html}`)).toEqual([]);
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
  });
});
