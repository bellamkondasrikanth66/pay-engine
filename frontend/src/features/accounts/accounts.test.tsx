import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { type Answer, FakeGateway, problem } from '@/test/gateway/fakeGateway';
import { uuid } from '@/test/gateway/data';
import { renderApp } from '@/test/render';

const row = async (name: string) =>
  (await screen.findByRole('link', { name: new RegExp(`^${name}$`) })).closest('tr')!;

async function openDialog(gateway = new FakeGateway()) {
  const app = renderApp('/accounts', gateway);
  await app.user.click(await screen.findByRole('button', { name: 'New account' }));
  const dialog = await screen.findByRole('dialog', { name: 'New account' });
  return { ...app, dialog };
}

async function fill({ user }: ReturnType<typeof renderApp>) {
  await user.type(screen.getByLabelText('First name'), 'Mia');
  await user.type(screen.getByLabelText('Last name'), 'Sullivan');
  await user.type(screen.getByLabelText('Email'), 'mia.sullivan@example.com');
}

describe('the accounts', () => {
  it('tells a missing wallet from an empty one', async () => {
    const gateway = new FakeGateway();
    gateway.accounts[3]!.cents = 0n;
    renderApp('/accounts', gateway);
    expect(await within(await row('Alex Morgan')).findByText('$25,000.00')).toBeVisible();
    expect(within(await row('Sophia Carter')).getByText('$0.00')).toBeVisible();
    const grace = await row('Grace Kim');
    expect(within(grace).getAllByText('No wallet')).not.toHaveLength(0);
    expect(grace).not.toHaveTextContent('$');
    // One request for all balances of the page, and no waiting for wallets of old accounts.
    expect(gateway.received('GET', '/api/v1/ledger/balances')).toHaveLength(1);
  });

  it('shows the accounts without the ledger, and no zero as a balance', async () => {
    const gateway = new FakeGateway().on('GET', '/api/v1/ledger/balances', () =>
      problem(503, 'SERVICE_UNAVAILABLE', 'The ledger is not available.'),
    );
    const { user } = renderApp('/accounts', gateway);
    expect(await screen.findByText('Balances are not available right now')).toBeVisible();
    expect(await row('Alex Morgan')).toHaveTextContent('Not available');
    expect(await row('Alex Morgan')).not.toHaveTextContent('$');
    gateway.restore();
    await user.click(screen.getByRole('button', { name: 'Load balances again' }));
    expect(await screen.findByText('$25,000.00')).toBeVisible();
  });

  it('searches and filters on the server', async () => {
    const { user, gateway, router } = renderApp('/accounts');
    await user.click(await screen.findByRole('combobox', { name: 'Statuses' }));
    await user.click(await screen.findByRole('option', { name: 'Frozen' }));
    expect(await row('Liam Turner')).toHaveTextContent('Frozen');
    expect(gateway.received('GET', '/api/v1/accounts').at(-1)!.query.get('status')).toBe('FROZEN');
    await user.type(screen.getByRole('searchbox'), 'alex');
    expect(await screen.findByText('No accounts found')).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(await row('Alex Morgan')).toBeVisible();
    expect(router.state.location.search).toBe('');
  });

  it('offers a payment only from an account that can pay', async () => {
    const { user, unmount } = renderApp(`/accounts/${uuid(1, 1)}`);
    await user.click(await screen.findByRole('button', { name: 'New payment' }));
    expect(await screen.findByRole('combobox', { name: 'From account' })).toHaveTextContent('Alex Morgan');
    unmount();
    renderApp(`/accounts/${uuid(1, 7)}`);
    expect(await screen.findByText('This account has no wallet')).toBeVisible();
    expect(screen.queryByRole('button', { name: 'New payment' })).toBeNull();
  });

  it('explains a frozen and an unknown account', async () => {
    const { unmount } = renderApp(`/accounts/${uuid(1, 6)}`);
    expect(await screen.findByText('This account is frozen')).toBeVisible();
    expect(screen.queryByRole('button', { name: 'New payment' })).toBeNull();
    unmount();
    renderApp(`/accounts/${uuid(1, 999)}`);
    expect(await screen.findByText('Account not found')).toBeVisible();
  });
});

describe('a new account', () => {
  it('needs a name and a valid address', async () => {
    const { user, gateway, dialog } = await openDialog();
    await user.type(screen.getByLabelText('Email'), 'mia');
    await user.click(within(dialog).getByRole('button', { name: 'Create account' }));
    expect(await screen.findByText('Enter a first name.')).toBeVisible();
    expect(screen.getByText(/Enter an email address, such as/)).toBeVisible();
    expect(gateway.received('POST', '/api/v1/customers')).toHaveLength(0);
  });

  it('is created with Enter as well', async () => {
    const app = await openDialog();
    await fill(app);
    await app.user.type(screen.getByLabelText('Email'), '{Enter}');
    expect(await screen.findByText('Account created')).toBeVisible();
  });

  it('creates the customer and the account, and follows its wallet', async () => {
    const app = await openDialog();
    await fill(app);
    await app.user.click(within(app.dialog).getByRole('button', { name: 'Create account' }));
    expect(await screen.findByText('Account created')).toBeVisible();
    expect(app.dialog).toHaveTextContent('Its wallet is being opened.');
    await waitFor(() => expect(app.dialog).toHaveTextContent('Its wallet is ready and empty.'), {
      timeout: 5000,
    });
    await app.user.click(screen.getByRole('link', { name: 'View account' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Mia Sullivan' })).toBeVisible();
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    // Nobody gave it any money.
    expect(await screen.findByText('$0.00')).toBeVisible();
    expect(screen.getByRole('button', { name: 'New payment' })).toBeVisible();
  });

  it('waits for a wallet that the ledger cannot open yet', async () => {
    const gateway = new FakeGateway();
    gateway.opensWallets = false;
    const app = await openDialog(gateway);
    await fill(app);
    await app.user.click(within(app.dialog).getByRole('button', { name: 'Create account' }));
    await app.user.click(await screen.findByRole('link', { name: 'View account' }));
    expect(await screen.findByText('The wallet is being opened')).toBeVisible();
    expect(screen.queryByRole('button', { name: 'New payment' })).toBeNull();
    expect(screen.queryByText('This account has no wallet')).toBeNull();

    gateway.opensWallets = true;
    await waitFor(() => expect(screen.queryByText('The wallet is being opened')).toBeNull(), {
      timeout: 8000,
    });
    expect(await screen.findByText('$0.00')).toBeVisible();
  }, 15_000);

  it('does not create the customer again if only the account failed', async () => {
    const gateway = new FakeGateway().on('POST', '/api/v1/accounts', () =>
      problem(503, 'SERVICE_UNAVAILABLE', 'The account service is not available.', {
        outcome: 'NOT_PERFORMED',
      }),
    );
    const app = await openDialog(gateway);
    await fill(app);
    await app.user.click(within(app.dialog).getByRole('button', { name: 'Create account' }));
    expect(await screen.findByText('The account was not created')).toBeVisible();
    gateway.restore();
    await app.user.click(within(app.dialog).getByRole('button', { name: 'Create account' }));
    expect(await screen.findByText('Account created')).toBeVisible();
    expect(gateway.received('POST', '/api/v1/customers')).toHaveLength(1);
  });

  it('asks the user to look before repeating something with an unknown outcome', async () => {
    const gateway = new FakeGateway().on('POST', '/api/v1/customers', (): Answer => 'no-answer');
    const app = await openDialog(gateway);
    await fill(app);
    await app.user.click(within(app.dialog).getByRole('button', { name: 'Create account' }));
    expect(await screen.findByText('We do not know whether the customer was created')).toBeVisible();
    expect(gateway.received('POST', '/api/v1/customers')).toHaveLength(1);
  });

  it('shows an address that is taken at its field', async () => {
    const app = await openDialog();
    await fill(app);
    await app.user.clear(screen.getByLabelText('Email'));
    await app.user.type(screen.getByLabelText('Email'), 'alex.morgan@example.com');
    await app.user.click(within(app.dialog).getByRole('button', { name: 'Create account' }));
    expect(await screen.findByText('A customer with this email address exists already.')).toBeVisible();
  });
});
