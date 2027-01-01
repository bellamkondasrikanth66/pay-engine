// Test 7: a steady load while failures.sh stops parts of the environment. Requests may fail then. What
// must not happen is a wrong amount, which the check of the ledger finds afterwards.
import { sleep } from 'k6';
import { Visitor, exitAll, expect, launchAll, pace } from './lib/visitor.js';
import { handleSummary, options as define, outcomes } from './lib/report.js';

export { handleSummary };

const visitors = Number(__ENV.VISITORS || 3);
const shared = define(['payment', 'balances'], {
    scenarios: { load: { executor: 'constant-vus', vus: visitors, duration: __ENV.DURATION || '60s', gracefulStop: '30s' } },
}, outcomes('COMPLETED', 'RETRY_SCHEDULED', 'PENDING_CONFIRMATION', 'FRAUD_REVIEW', 'server_error', 'REJECTED'));
for (const outcome of ['server_error', 'timeout', 'connection']) shared.thresholds[`api_requests{outcome:${outcome}}`] = ['count>=0'];
export const options = shared;

export const setup = () => launchAll(visitors);
export const teardown = exitAll;

export default function (sessions) {
    const visitor = new Visitor(sessions[__VU - 1]);
    const accounts = visitor.checking();
    const started = Date.now();
    visitor.balances();
    const turn = __ITER % accounts.length;
    const { response } = visitor.pay(accounts[turn], accounts[(turn + 1) % accounts.length], '2.00', { limit: 0 });
    // 401: sessions end when Redis restarts, and the visitor would have to launch the demo again.
    expect([0, 201, 202, 401, 422, 429, 503, 504].includes(response.status), 'unexpected_answer', String(response.status));
    sleep(0.1);
    pace(started, 7);
}
