import { readable } from '@/lib/text';

import type { Account } from './api';

/** "Checking · PE048213977105" */
export const describeAccount = ({ accountType, accountNumber }: Account) =>
  `${readable(accountType)} · ${accountNumber}`;
