import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { FakeGateway, problem } from '@/test/gateway/fakeGateway';
import { renderApp } from '@/test/render';

describe('the notifications', () => {
  it('marks one as read, and the number at the bell follows', async () => {
    const { user, gateway } = renderApp('/notifications');
    expect(await screen.findByRole('button', { name: 'Notifications, 3 unread' })).toBeVisible();
    const [first] = await screen.findAllByRole('button', { name: /^Mark as read/ });
    await user.click(first!);
    expect(await screen.findByRole('button', { name: 'Notifications, 2 unread' })).toBeVisible();
    expect(gateway.received('PATCH', '/api/v1/notifications/:id/read')).toHaveLength(1);
    await waitFor(() => expect(screen.getAllByRole('button', { name: /^Mark as read/ })).toHaveLength(2));
  });

  it('does not pretend that a refused change worked', async () => {
    const gateway = new FakeGateway().on('PATCH', '/api/v1/notifications/:id/read', () =>
      problem(429, 'RATE_LIMITED', 'Too many requests. Try again later.'),
    );
    const { user } = renderApp('/notifications', gateway);
    const [first] = await screen.findAllByRole('button', { name: /^Mark as read/ });
    await user.click(first!);
    expect(await screen.findByText('The notification could not be marked as read. Try again.')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Notifications, 3 unread' })).toBeVisible();
    await waitFor(() => expect(screen.getAllByRole('button', { name: /^Mark as read/ })).toHaveLength(3));
  });

  it('filters by what was read', async () => {
    const { user, router } = renderApp('/notifications');
    const filters = await screen.findByRole('group', { name: 'Show' });
    await user.click(within(filters).getByRole('button', { name: /^Unread/ }));
    expect(router.state.location.search).toBe('?show=unread');
    expect(await screen.findByText('1–3 of 3 notifications')).toBeVisible();
  });

  it('leads from the bell to the payment and marks it as read', async () => {
    const { user, gateway, router } = renderApp('/');
    await user.click(await screen.findByRole('button', { name: 'Notifications, 3 unread' }));
    const [latest] = await screen.findAllByRole('link', { name: /^Unread:/ });
    await user.click(latest!);
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`/payments/${gateway.notifications[0]!.paymentId}`),
    );
    expect(await screen.findByRole('button', { name: 'Notifications, 2 unread' })).toBeVisible();
  });

  it('explains an empty list', async () => {
    const gateway = new FakeGateway();
    gateway.notifications = [];
    renderApp('/notifications', gateway);
    expect(await screen.findByText('No notifications yet')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Notifications' })).toBeVisible();
  });
});
