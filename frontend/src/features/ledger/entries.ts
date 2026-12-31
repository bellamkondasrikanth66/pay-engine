import type { LedgerEntry } from './api';

/**
 * A customer's wallet is a liability of PayEngine: the system owes that money to the customer. In a
 * ledger, a credit increases a liability and a debit decreases it.
 */
export const increasesWallet = (entryType: LedgerEntry['entryType']) => entryType === 'CREDIT';

const SYSTEM_ACCOUNTS: Record<string, string> = { SYSTEM_FUNDING_USD: 'System funding (USD)' };

export const describeSystemAccount = (code: string) => SYSTEM_ACCOUNTS[code] ?? code;
