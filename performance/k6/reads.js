// Test 2: pages of the dashboard, at a pace that stays below every quota. VISITORS is 1, 3, 5 or 10.
import { Visitor, dashboard, exitAll, expect, launchAll, pace } from './lib/visitor.js';
import { handleSummary, options as define } from './lib/report.js';

export { handleSummary };

const visitors = Number(__ENV.VISITORS || 1);
const names = ['summary', 'timeline', 'payments', 'payment_search', 'accounts', 'balances', 'notifications', 'simulations', 'fraud_summary'];

export const options = define(names, {
    scenarios: { reads: { executor: 'constant-vus', vus: visitors, duration: __ENV.DURATION || '60s' } },
});

export const setup = () => launchAll(visitors);
export const teardown = exitAll;

export default function (sessions) {
    const visitor = new Visitor(sessions[__VU - 1]);
    const started = Date.now();
    const { summary, timeline, recent, fraud } = dashboard();
    const ids = visitor.accounts.map((account) => `accountId=${account.id}`).join('&');
    const responses = [
        ...visitor.getAll([summary, timeline, recent, fraud]),
        ...visitor.getAll([['accounts', '/accounts?size=20'], ['balances', `/ledger/balances?${ids}`]]),
        ...visitor.getAll([['payment_search', '/payments?status=COMPLETED&size=20&sort=amount,desc']]),
        ...visitor.getAll([['notifications', '/notifications?size=20'], ['simulations', '/simulations']]),
    ];
    expect(responses.every((response) => response.status === 200), 'read', responses.map((r) => r.status).join(' '));
    // Six of them count against the quota of 120 reads per minute.
    pace(started, 3.2);
}
