import { act, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { type Answer, FakeGateway, type FakeRequest, problem } from '@/test/gateway/fakeGateway';
import { renderApp } from '@/test/render';

import { tellOtherTabs } from './tabs';
import { formatTimeLeft } from './text';

const SESSIONS = '/api/v1/demo/sessions';

const newVisitor = () => {
  const gateway = new FakeGateway();
  gateway.sessions.current = null;
  return gateway;
};

const launchButton = () => screen.findByRole('button', { name: 'Launch Interactive Demo' });
const dashboard = () => screen.findByRole('heading', { level: 1, name: 'Overview' });
const welcome = () => screen.findByRole('heading', { level: 1, name: 'Explore PayEngine' });
const dataRequests = (gateway: FakeGateway) =>
  gateway.requests.filter(({ path }) => !path.startsWith(SESSIONS));

type User = ReturnType<typeof renderApp>['user'];

async function choose(user: User, item: string) {
  await user.click(await screen.findByRole('button', { name: /Sandbox/ }));
  await user.click(await screen.findByRole('menuitem', { name: item }));
}

async function resetDemo(user: User) {
  await choose(user, 'Reset Demo');
  const dialog = await screen.findByRole('alertdialog', { name: 'Reset the demo?' });
  await user.click(within(dialog).getByRole('button', { name: 'Reset Demo' }));
}

/** An endpoint whose answer the test holds back. */
function delayed(gateway: FakeGateway, method: string, path: string) {
  let release: (answer: Answer) => void = () => undefined;
  const answer = new Promise<Answer>((resolve) => (release = resolve));
  gateway.on(method, path, () => answer);
  return (value: Answer) => release(value);
}

describe('the welcome page', () => {
  it('is what a visitor without a demo sees, and it loads no financial data', async () => {
    const { gateway } = renderApp('/', newVisitor());
    await welcome();
    expect(screen.getByText('Interactive Sandbox')).toBeVisible();
    expect(
      screen.getByText(
        'Experience distributed payment processing, fraud detection and financial reconciliation using virtual money.',
      ),
    ).toBeVisible();
    expect(
      screen.getByText(
        'All transactions use virtual money. No registration or real financial information is required.',
      ),
    ).toBeVisible();
    expect(screen.getAllByRole('heading', { level: 2 }).map((title) => title.textContent)).toEqual([
      'Virtual Payments',
      'Double-Entry Ledger',
      'Fraud Detection',
      'Automated Reconciliation',
      'Event-Driven Notifications',
      'Payment Recovery',
    ]);
    expect(screen.getByRole('link', { name: 'View Source Code' })).toHaveAttribute(
      'href',
      'https://github.com/bellamkondasrikanth66/pay-engine',
    );
    expect(screen.queryByRole('button', { name: 'Open it' })).toBeNull();
    expect(dataRequests(gateway)).toEqual([]);
  });

  it('shows the picture of the dashboard larger, until it is closed', async () => {
    const { user } = renderApp('/', newVisitor());
    await welcome();
    const enlarge = screen.getByRole('button', { name: /^Enlarge the picture:\s*The PayEngine dashboard/ });

    await user.click(enlarge);
    const dialog = await screen.findByRole('dialog', { name: 'Dashboard preview' });
    expect(within(dialog).getByRole('img', { name: /^The PayEngine dashboard/ })).toBeVisible();
    await user.click(within(dialog).getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(enlarge).toHaveFocus();

    await user.keyboard('{Enter}');
    await screen.findByRole('dialog', { name: 'Dashboard preview' });
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(enlarge).toHaveFocus();
  });

  it('answers the address of any page of the dashboard', async () => {
    const { router, gateway } = renderApp('/payments', newVisitor());
    await welcome();
    expect(router.state.location.pathname).toBe('/');
    expect(dataRequests(gateway)).toEqual([]);
  });

  it('says so if PayEngine cannot be reached', async () => {
    const gateway = newVisitor().on('GET', `${SESSIONS}/current`, () => 'no-answer');
    const { user } = renderApp('/', gateway);
    expect(await screen.findByRole('alert')).toHaveTextContent('PayEngine cannot be reached at the moment.');
    gateway.restore();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    await welcome();
  });
});

describe('launching a demo', () => {
  it('shows the stages of the backend and then the dashboard', async () => {
    const gateway = newVisitor();
    gateway.sessions.stages = ['REGISTRATION', 'BALANCES', 'ACTIVITY'];
    const { user } = renderApp('/', gateway);
    await user.click(await launchButton());
    expect(await screen.findByRole('heading', { name: 'Preparing your sandbox' })).toBeVisible();
    const current = () => screen.queryByRole('listitem', { current: 'step' })?.textContent;
    await waitFor(() => expect(current()).toBe('Initializing virtual balances'));
    expect(dataRequests(gateway)).toEqual([]);
    await waitFor(() => expect(current()).toBe('Preparing payment activity'));
    await dashboard();
  });

  it('sends one request for two clicks', async () => {
    const gateway = newVisitor();
    const { user } = renderApp('/', gateway);
    await user.dblClick(await launchButton());
    await dashboard();
    expect(gateway.received('POST', SESSIONS)).toHaveLength(1);
    expect(gateway.sessions.launches).toBe(2); // The first one is that of the fake gateway itself.
  });

  it('asks for the same workspace again if the answer was lost', async () => {
    const gateway = newVisitor();
    gateway.on('POST', SESSIONS, (request: FakeRequest) => {
      gateway.sessions.handle(request);
      gateway.sessions.current = null; // The cookie was in the answer.
      return 'no-answer';
    });
    const { user } = renderApp('/', gateway);
    await user.click(await launchButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The demo could not be launched, because PayEngine does not answer. Please try again.',
    );
    gateway.restore();
    await user.click(await launchButton());
    await waitFor(() => expect(gateway.received('POST', SESSIONS)).toHaveLength(2));
    const [first, second] = gateway.received('POST', SESSIONS);
    expect(first?.headers['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/);
    expect(second?.headers['idempotency-key']).toBe(first?.headers['idempotency-key']);
  });

  it('uses a new key if the earlier workspace has ended', async () => {
    const gateway = newVisitor();
    gateway.on('POST', SESSIONS, () => {
      gateway.restore();
      return problem(409, 'LAUNCH_OUTDATED', 'Launch with a new key.');
    });
    const { user } = renderApp('/', gateway);
    await user.click(await launchButton());
    await dashboard();
    const [first, second] = gateway.received('POST', SESSIONS);
    expect(second?.headers['idempotency-key']).not.toBe(first?.headers['idempotency-key']);
  });

  it.each([
    [
      problem(503, 'DEMO_CAPACITY_REACHED', 'Full.'),
      'All demo workspaces are currently in use. Please try again shortly.',
    ],
    [
      {
        ...problem(429, 'RATE_LIMIT_EXCEEDED', 'Too many requests.'),
        headers: { 'Retry-After': '700' },
      },
      'The demo has been launched too often in a short time. Try again in 12 minutes.',
    ],
  ])('explains why there is no workspace (%#)', async (answer, message) => {
    const gateway = newVisitor().on('POST', SESSIONS, () => answer);
    const { user } = renderApp('/', gateway);
    await user.click(await launchButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
    expect(await launchButton()).toBeEnabled();
  });

  it('can be tried again if the preparation failed', async () => {
    const gateway = new FakeGateway();
    gateway.sessions.start('FAILED');
    const { user } = renderApp('/', gateway);
    expect(await screen.findByText('Your sandbox could not be prepared')).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    await dashboard();
  });
});

describe('the requests of a demo', () => {
  it('carry the generation, and the CSRF token if they change something', async () => {
    const { gateway, user } = renderApp('/notifications');
    const [unread] = await screen.findAllByRole('button', { name: /Mark as read/ });
    await user.click(unread!);
    await waitFor(() => expect(gateway.received('PATCH', '/api/v1/notifications/:id/read')).toHaveLength(1));
    const [change] = gateway.received('PATCH', '/api/v1/notifications/:id/read');
    expect(change?.headers).toMatchObject({
      'x-csrf-token': 'csrf-token-1',
      'x-workspace-generation': '1',
    });
    const [read] = gateway.received('GET', '/api/v1/notifications');
    expect(read?.headers).toMatchObject({ 'x-workspace-generation': '1' });
    expect(read?.headers).not.toHaveProperty('x-csrf-token');
  });

  it('leave nothing in the storage of the browser that opens the session', async () => {
    renderApp('/');
    await dashboard();
    const stored = JSON.stringify([{ ...localStorage }, { ...sessionStorage }]);
    expect(stored).not.toContain('csrf');
    expect(Object.keys(sessionStorage)).toEqual(['payengine.workspace']);
  });
});

describe('the session menu', () => {
  it('says how much time is left', async () => {
    const { user } = renderApp('/');
    await user.click(await screen.findByRole('button', { name: /Sandbox/ }));
    const menu = await screen.findByRole('menu');
    expect(within(menu).getByText('Demo active')).toBeVisible();
    expect(menu).toHaveTextContent('2 h 0 min remaining.');
    expect(within(menu).getByRole('menuitem', { name: 'View GitHub' })).toHaveAttribute(
      'href',
      'https://github.com/bellamkondasrikanth66/pay-engine',
    );
  });

  it('is in the menu of a phone as well', async () => {
    const { user } = renderApp('/');
    await user.click(await screen.findByRole('button', { name: 'Open navigation' }));
    const drawer = await screen.findByRole('dialog', { name: 'PayEngine' });
    await user.click(within(drawer).getByRole('button', { name: /Sandbox/ }));
    await user.click(await screen.findByRole('menuitem', { name: 'Reset Demo' }));
    expect(await screen.findByRole('alertdialog', { name: 'Reset the demo?' })).toBeVisible();
  });
});

describe('resetting the demo', () => {
  it('opens the dashboard of a new workspace without anything of the old one', async () => {
    localStorage.setItem('payengine.theme', 'dark');
    const { gateway, user, router, queryClient } = renderApp('/payments');
    await screen.findByRole('heading', { level: 1, name: 'Payments' });
    sessionStorage.setItem('payengine.pending-refund.1', '{}');
    gateway.sessions.stages = ['REGISTRATION', 'ACCOUNTS', 'BALANCES'];
    await resetDemo(user);

    expect(await screen.findByText('Creating demo accounts')).toBeVisible();
    expect(
      queryClient
        .getQueryCache()
        .getAll()
        .map(({ queryKey }) => queryKey),
    ).toEqual([['session']]);
    expect(sessionStorage.getItem('payengine.pending-refund.1')).toBeNull();
    const before = gateway.requests.length;
    await dashboard();
    expect(router.state.location.pathname).toBe('/');
    expect(document.documentElement).toHaveClass('dark');
    const later = gateway.requests.slice(before).filter(({ path }) => !path.startsWith(SESSIONS));
    expect(new Set(later.map(({ headers }) => headers['x-workspace-generation']))).toEqual(new Set(['2']));
  });

  it('asks first, and does nothing without a yes', async () => {
    const { gateway, user } = renderApp('/');
    await dashboard();
    await choose(user, 'Reset Demo');
    const dialog = await screen.findByRole('alertdialog', { name: 'Reset the demo?' });
    expect(dialog).toHaveTextContent('A fresh demo workspace opens');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(gateway.received('POST', `${SESSIONS}/current/reset`)).toEqual([]);
  });

  it('cannot be started twice, and keeps the workspace if it fails', async () => {
    const gateway = new FakeGateway();
    const answer = delayed(gateway, 'POST', `${SESSIONS}/current/reset`);
    const { user } = renderApp('/', gateway);
    await dashboard();
    await resetDemo(user);
    const button = await screen.findByRole('button', { name: 'Resetting' });
    expect(button).toBeDisabled();
    await user.click(button);
    expect(gateway.received('POST', `${SESSIONS}/current/reset`)).toHaveLength(1);
    answer({
      ...problem(429, 'RATE_LIMIT_EXCEEDED', 'Too many requests.'),
      headers: { 'Retry-After': '60' },
    });
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The demo has been reset too often in a short time. Try again in 1 minute.',
    );
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(await dashboard()).toBeVisible();
  });

  it('discards an answer that belongs to the old workspace', async () => {
    const gateway = new FakeGateway();
    const answer = delayed(gateway, 'GET', '/api/v1/notifications/summary');
    const { user } = renderApp('/', gateway);
    await dashboard();
    gateway.restore();
    gateway.notifications.length = 0;
    await resetDemo(user);
    await waitFor(() => expect(gateway.sessions.current?.generation).toBe(2));
    await dashboard();
    await act(async () => {
      answer({ status: 200, body: { total: 77, unread: 77, read: 0, byType: {} } });
      await Promise.resolve();
    });
    expect(await screen.findByRole('button', { name: /Notifications/ })).not.toHaveAccessibleName(/77/);
  });
});

describe('leaving the demo', () => {
  it('ends the session at the gateway and forgets everything', async () => {
    const { gateway, user, queryClient } = renderApp('/accounts');
    await screen.findByRole('heading', { level: 1, name: 'Accounts' });
    await choose(user, 'Exit Demo');
    await welcome();
    expect(gateway.received('DELETE', `${SESSIONS}/current`)).toHaveLength(1);
    expect(gateway.sessions.current).toBeNull();
    expect(screen.getByRole('alert')).toHaveTextContent('You have left the demo.');
    expect(
      queryClient
        .getQueryCache()
        .getAll()
        .map(({ queryKey }) => queryKey),
    ).toEqual([['session']]);
    expect(sessionStorage).toHaveLength(0);
  });

  it('stays if the gateway did not hear about it', async () => {
    const gateway = new FakeGateway().on('DELETE', `${SESSIONS}/current`, () => 'no-answer');
    const { user } = renderApp('/', gateway);
    await dashboard();
    await choose(user, 'Exit Demo');
    expect(await screen.findByText(/The demo could not be ended/)).toBeVisible();
    expect(await dashboard()).toBeVisible();
  });
});

describe('the end of a session', () => {
  const endingIn = (seconds: number, atTheLatest = seconds + 3600) => {
    const gateway = new FakeGateway();
    const session = gateway.sessions.current!;
    session.expiresAt = Date.now() + seconds * 1000;
    session.endsAt = Date.now() + atTheLatest * 1000;
    return gateway;
  };

  it('is announced two minutes before, and the visitor can continue', async () => {
    const { gateway, user } = renderApp('/', endingIn(110));
    const dialog = await screen.findByRole('alertdialog', { name: 'Are you still there?' });
    expect(within(dialog).getByRole('timer')).toHaveTextContent(/^1:(50|4\d)$/);
    await user.click(within(dialog).getByRole('button', { name: 'Continue Demo' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(gateway.received('POST', `${SESSIONS}/current/extend`)).toHaveLength(1);
    expect(gateway.sessions.current?.expiresAt).toBe(Date.now() + 30 * 60_000);
  });

  it('cannot be put off beyond the longest duration', async () => {
    const { gateway, user } = renderApp('/', endingIn(90, 90));
    const dialog = await screen.findByRole('alertdialog', { name: 'Your demo is about to end' });
    expect(within(dialog).queryByRole('button', { name: 'Continue Demo' })).toBeNull();
    await user.click(within(dialog).getByRole('button', { name: 'Use the remaining time' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(gateway.received('POST', `${SESSIONS}/current/extend`)).toEqual([]);
  });

  it('is far away: there is no warning', async () => {
    renderApp('/', endingIn(125));
    await dashboard();
    expect(screen.queryByRole('alertdialog')).toBeNull();
  });

  it('leads to the welcome page, and nothing is sent again', async () => {
    const gateway = endingIn(60);
    const { queryClient } = renderApp('/payments', gateway);
    await screen.findByRole('alertdialog');
    sessionStorage.setItem('payengine.pending-payment', '{}');
    gateway.sessions.expire();
    vi.setSystemTime(Date.now() + 61_000);
    await welcome();
    expect(screen.getByRole('alert')).toHaveTextContent('Your demo has ended.');
    expect(
      queryClient
        .getQueryCache()
        .getAll()
        .map(({ queryKey }) => queryKey),
    ).toEqual([['session']]);
    expect(sessionStorage).toHaveLength(0);
    expect(gateway.requests.filter(({ method }) => method !== 'GET')).toEqual([]);
  });

  it('is noticed as soon as the gateway refuses a request', async () => {
    const { gateway, user } = renderApp('/');
    await dashboard();
    gateway.sessions.expire();
    const navigation = screen.getByRole('navigation', { name: 'Main' });
    await user.click(within(navigation).getByRole('link', { name: 'Accounts' }));
    await welcome();
    expect(screen.getByRole('alert')).toHaveTextContent('Your demo has ended.');
  });

  it('is still explained after the page was loaded again', async () => {
    const { unmount, gateway } = renderApp('/');
    await dashboard();
    unmount();
    gateway.sessions.expire();
    renderApp('/payments', gateway);
    await welcome();
    expect(screen.getByRole('alert')).toHaveTextContent('Your demo has ended.');
  });
});

describe('a visitor who is active', () => {
  it('continues by clicking, at most once a minute, but never by loading data', async () => {
    const { gateway, user, queryClient } = renderApp('/');
    await dashboard();
    const extensions = () => gateway.received('POST', `${SESSIONS}/current/extend`).length;
    await act(() => queryClient.invalidateQueries());
    await user.click(document.body);
    expect(extensions()).toBe(0);
    vi.setSystemTime(Date.now() + 61_000);
    await act(() => queryClient.invalidateQueries());
    expect(extensions()).toBe(0);
    await user.click(document.body);
    await user.click(document.body);
    await waitFor(() => expect(extensions()).toBe(1));
  });
});

describe('several tabs', () => {
  it('all leave when one of them does', async () => {
    const { gateway } = renderApp('/accounts');
    await screen.findByRole('heading', { level: 1, name: 'Accounts' });
    gateway.sessions.expire();
    act(() => tellOtherTabs('ended'));
    await welcome();
    expect(screen.getByRole('alert')).toHaveTextContent('You have left the demo.');
  });

  it('all show the new workspace after a reset', async () => {
    const gateway = new FakeGateway();
    const { router } = renderApp(`/payments/${gateway.payments[0]!.id}`, gateway);
    await screen.findByRole('heading', { level: 1 });
    gateway.sessions.replace();
    act(() => tellOtherTabs('changed'));
    await dashboard();
    expect(router.state.location.pathname).toBe('/');
  });

  it('that heard nothing learn it from the gateway, without paying in the wrong workspace', async () => {
    const { gateway, user } = renderApp('/notifications');
    const [unread] = await screen.findAllByRole('button', { name: /Mark as read/ });
    const count = () => gateway.notifications.filter(({ readAt }) => readAt === null).length;
    const before = count();
    gateway.sessions.replace();
    await user.click(unread!);
    await dashboard();
    expect(count()).toBe(before);
  });
});

describe('the development workspace', () => {
  it('opens only where the gateway offers it, in this tab and without a session', async () => {
    const gateway = newVisitor();
    gateway.sessions.developmentAccess = true;
    const { user } = renderApp('/', gateway);
    await user.click(await screen.findByRole('button', { name: 'Open it' }));
    await dashboard();
    const requests = dataRequests(gateway);
    expect(requests.length).toBeGreaterThan(0);
    expect(requests.every(({ headers }) => headers['x-development-access'] === 'true')).toBe(true);
    expect(gateway.received('POST', SESSIONS)).toEqual([]);

    await user.click(screen.getByRole('button', { name: /Sandbox/ }));
    expect(await screen.findByText('Development workspace')).toBeVisible();
    expect(screen.queryByRole('menuitem', { name: 'Reset Demo' })).toBeNull();
    await user.click(screen.getByRole('menuitem', { name: 'Leave workspace' }));
    await welcome();
    expect(sessionStorage).toHaveLength(0);
  });

  it('is not used any more when the gateway stops offering it', async () => {
    sessionStorage.setItem('payengine.workspace', 'development');
    const { gateway } = renderApp('/', newVisitor());
    await welcome();
    expect(dataRequests(gateway)).toEqual([]);
  });
});

it.each([
  [7200, '2 h 0 min'],
  [6719.5, '1 h 52 min'],
  [599, '9 min'],
  [119.2, '2:00'],
  [64, '1:04'],
  [0, '0:00'],
])('writes %d seconds as %s', (seconds, text) => {
  expect(formatTimeLeft(seconds)).toBe(text);
});
