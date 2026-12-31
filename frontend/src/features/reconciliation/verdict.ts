import { readable } from '@/lib/text';

import type { ReconciliationSummary } from './api';

export type Verdict = { kind: 'success' | 'info' | 'warning' | 'error'; title: string; text: string };

/**
 * Only the service decides whether everything is clean. If it does not say so, this names the most
 * serious reason, and never sounds like an all-clear.
 */
export function judge(summary: ReconciliationSummary): Verdict {
  if (summary.clean) {
    return {
      kind: 'success',
      title: 'Payments and ledger agree',
      text: 'The latest run examined all records in its scope and found no difference.',
    };
  }
  if (summary.lastSuccessfulRunAt === null && summary.latestRunResult === null) {
    return {
      kind: 'info',
      title: 'Nothing has been verified yet',
      text: 'No reconciliation run has finished, so nothing is known about the records.',
    };
  }
  if (summary.ledger?.consistent === false) {
    return {
      kind: 'error',
      title: 'The ledger does not agree with itself',
      text: 'Its balances do not match its journal. This has to be investigated first.',
    };
  }
  if (summary.confirmedDiscrepancies > 0) {
    return {
      kind: 'error',
      title: 'There are confirmed discrepancies',
      text: 'Payments and ledger disagree about some records. An amount under investigation is not a loss.',
    };
  }
  if (summary.inconclusiveRecords > 0) {
    return {
      kind: 'warning',
      title: 'Not everything could be verified',
      text: 'No discrepancy is confirmed. For some records, the evidence is missing or contradicts itself.',
    };
  }
  if (summary.pendingVerification > 0) {
    return {
      kind: 'warning',
      title: 'Some records are not verified yet',
      text: 'They are new, changed or unfinished, and a later run will examine them.',
    };
  }
  return {
    kind: 'warning',
    title: 'Not completely clean',
    text: 'No discrepancy is open, but the service does not report a clean result. Known exceptions remain, or the latest run was incomplete.',
  };
}

const RESULTS: Record<string, string> = {
  CLEAN: 'Clean',
  ACKNOWLEDGED_EXCEPTIONS: 'Only acknowledged exceptions',
  UNDECIDED_RECORDS: 'Undecided records',
  // The service counts inconclusive findings here as well, so "discrepancies" would say too much.
  DISCREPANCIES: 'Open findings',
  INCOMPLETE: 'Incomplete',
};

export const describeResult = (result: string) => RESULTS[result] ?? readable(result);
