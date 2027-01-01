// Test 3: payments of every outcome. The fraud rules hold the sixth payment of an account within a
// minute, so each account pays only once in 15 seconds. The sample payments from the opening of a workspace
// count as well, so a few payments of the first minute may be held: that is a right answer, and it is
// reported as an outcome of its own. VISITORS and DURATION can be chosen.
import { Visitor, exitAll, expect, launchAll, pace } from './lib/visitor.js';
import { handleSummary, options as define, outcomes } from './lib/report.js';

export { handleSummary };

const visitors = Number(__ENV.VISITORS || 5);

export const options = define(['payment', 'payment_repeated', 'payment_status', 'payment_refused'], {
    scenarios: { payments: { executor: 'constant-vus', vus: visitors, duration: __ENV.DURATION || '60s' } },
}, outcomes('COMPLETED', 'INSUFFICIENT_FUNDS', 'PAYMENT_DECLINED', 'FRAUD_REVIEW', 'repeated', 'rate_limited'));

export const setup = () => launchAll(visitors);
export const teardown = exitAll;

export default function (sessions) {
    const visitor = new Visitor(sessions[__VU - 1]);
    const accounts = visitor.checking();
    const started = Date.now();
    const source = accounts[__ITER % accounts.length];
    const destination = accounts[(__ITER + 1) % accounts.length];
    if (__ITER % 10 === 9) {
        // A savings account that is still empty after the start, or nearly so.
        const empty = visitor.accounts.find((account) => account.accountType === 'SAVINGS').id;
        const { outcome, response } = visitor.pay(empty, destination, '4900.00', { name: 'payment_refused' });
        expect(response.status === 422, 'not_refused', `${response.status} ${outcome}`);
    } else {
        const key = crypto.randomUUID();
        const amount = `${1 + (__ITER % 9)}.${10 + (__ITER % 80)}`;
        const { id, outcome, response } = visitor.pay(source, destination, amount, { key });
        expect(['COMPLETED', 'FRAUD_REVIEW'].includes(outcome), 'payment_not_completed', `${response.status} ${outcome}`);
        if (id && __ITER % 3 === 0) visitor.get('payment_status', `/payments/${id}`);
        if (id && __ITER % 5 === 0) {
            const again = visitor.pay(source, destination, amount, { key, name: 'payment_repeated' });
            expect(again.id === id && again.response.status === 200, 'repetition', `${again.response.status} ${again.id}`);
        }
    }
    pace(started, 3);
}
