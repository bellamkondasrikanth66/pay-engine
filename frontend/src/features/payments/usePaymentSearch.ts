import { useQuery } from '@tanstack/react-query';

import { accountListQuery, MAX_IDS } from '@/features/accounts/queries';

export type TextSearch =
  | { kind: 'filter'; reference?: string; accountId?: string[] }
  | { kind: 'loading' }
  | { kind: 'error'; error: unknown; retry: () => void }
  /** Nothing can match, and this is why. */
  | { kind: 'no-match'; reason: string };

const REFERENCE = /^PAY-[0-9A-Z]{12}$/;

/**
 * Payments contain references and account IDs, but no names. A name is therefore looked up in the
 * account service first, and the payments of the accounts that were found are searched next.
 *
 * @param account limits the search to one account, which leaves only references to look for
 */
export function usePaymentSearch(text: string, account = ''): TextSearch {
  const reference = text.toUpperCase();
  const byReference = reference.startsWith('PAY-');
  const byName = text !== '' && !byReference && account === '';
  const accounts = useQuery({
    ...accountListQuery({ search: text, page: 0, size: MAX_IDS }),
    placeholderData: undefined,
    enabled: byName,
  });

  if (byReference) {
    return REFERENCE.test(reference)
      ? { kind: 'filter', reference, accountId: account ? [account] : undefined }
      : { kind: 'no-match', reason: 'Enter the complete reference, such as PAY-6TBFNW49XBDX.' };
  }
  if (text !== '' && account !== '') {
    return {
      kind: 'no-match',
      reason:
        'With an account selected, you can search for a payment reference. Remove the account to search by name.',
    };
  }
  if (!byName) {
    return { kind: 'filter', accountId: account ? [account] : undefined };
  }
  if (accounts.data) {
    const ids = accounts.data.content.map(({ id }) => id);
    return ids.length > 0
      ? { kind: 'filter', accountId: ids }
      : { kind: 'no-match', reason: `No customer or account number matches “${text}”.` };
  }
  return accounts.isError
    ? { kind: 'error', error: accounts.error, retry: () => void accounts.refetch() }
    : { kind: 'loading' };
}
