// Test 9: everybody at once. VISITORS start their demos in the same moment and then send 25 requests each
// without a pause, 5 of them payments. ROUNDS repeats it with new visitors.
import { Visitor, expect } from './lib/visitor.js';
import { handleSummary, options as define, outcomes } from './lib/report.js';

export { handleSummary };

export const options = define(['payments', 'accounts', 'balances', 'notifications', 'payment'], {
    scenarios: {
        burst: { executor: 'per-vu-iterations', vus: Number(__ENV.VISITORS || 10), iterations: Number(__ENV.ROUNDS || 1), maxDuration: '10m' },
    },
}, outcomes('COMPLETED', 'FRAUD_REVIEW'));

export default function () {
    const visitor = new Visitor();
    if (!expect(visitor.launch(), 'workspace_not_ready', 'launch')) return;
    const accounts = visitor.checking();
    for (let round = 0; round < 5; round++) {
        visitor.getAll([['payments', '/payments?size=20']]);
        visitor.getAll([['accounts', '/accounts?size=20']]);
        visitor.balances();
        visitor.getAll([['notifications', '/notifications?size=20']]);
        const { outcome, response } = visitor.pay(accounts[round % accounts.length], accounts[(round + 1) % accounts.length], '2.00');
        expect(['COMPLETED', 'FRAUD_REVIEW'].includes(outcome), 'payment_not_completed', `${response.status} ${outcome}`);
    }
    visitor.exit();
}
