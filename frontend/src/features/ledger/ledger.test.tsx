import { screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { uuid } from '@/test/gateway/data';
import { FakeGateway } from '@/test/gateway/fakeGateway';
import { renderApp } from '@/test/render';

describe('the ledger', () => {
  it('asks for an account first', async () => {
    const { user, router } = renderApp('/ledger');
    await user.click(await screen.findByRole('combobox', { name: 'Account' }));
    // Nothing is paid here, so frozen accounts can be chosen as well.
    await user.click(await screen.findByRole('option', { name: /Liam Turner/ }));
    expect(router.state.location.search).toBe(`?account=${uuid(1, 6)}`);
    expect(await screen.findByText('No entries yet')).toBeVisible();
  });

  it('shows each amount as a debit or a credit, and both sides of a transaction', async () => {
    const { user } = renderApp(`/ledger?account=${uuid(1, 1)}`);
    const table = await screen.findByRole('table', { name: 'Ledger entries, newest first' });
    const [, first] = within(table).getAllByRole('row');
    expect(within(first!).getAllByText('None')).toHaveLength(1);

    await user.click(within(first!).getByRole('button', { name: /show transaction/ }));
    const drawer = await screen.findByRole('dialog', { name: 'Ledger transaction' });
    const total = await within(drawer).findByRole('row', { name: /^Total/ });
    const [debit, credit] = within(total).getAllByRole('cell');
    expect(debit).toHaveTextContent(/^\$[\d,]+\.\d{2}$/);
    expect(debit?.textContent).toBe(credit?.textContent);
    expect(within(drawer).getByText('Selected account')).toBeVisible();
  });

  it('cannot change anything', async () => {
    renderApp(`/ledger?account=${uuid(1, 1)}`);
    await screen.findByRole('table');
    expect(screen.queryByRole('button', { name: /post|deposit|reverse|edit|delete|correct/i })).toBeNull();
  });

  it('explains an account without a wallet', async () => {
    const gateway = new FakeGateway();
    renderApp(`/ledger?account=${uuid(1, 7)}`, gateway);
    expect(await screen.findByText(/The ledger does not know this account yet/)).toBeVisible();
  });
});
