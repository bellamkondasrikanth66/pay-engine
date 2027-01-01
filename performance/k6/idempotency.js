// Test 6: repeated requests at the same moment, and an account that cannot pay for all of its payments.
import http from 'k6/http';
import { sleep } from 'k6';
import { Visitor, exitAll, expect, launchAll } from './lib/visitor.js';
import { handleSummary, options as define } from './lib/report.js';

export { handleSummary };

const visitors = Number(__ENV.VISITORS || 3);
const API = 'http://localhost:18080/api/v1';

export const options = define(['payment_burst'], {
    scenarios: { bursts: { executor: 'per-vu-iterations', vus: visitors, iterations: 1, maxDuration: '3m' } },
});

// The key is the same for all visitors. It must mean something else in each workspace.
export const setup = () => ({ sessions: launchAll(visitors), shared: crypto.randomUUID() });
export const teardown = ({ sessions }) => exitAll(sessions);

function burst(visitor, bodies, keys) {
    const requests = bodies.map((body, i) => ['POST', `${API}/payments`, JSON.stringify(body),
        visitor.params('payment_burst', { 'Content-Type': 'application/json', 'Idempotency-Key': keys[i] })]);
    return http.batch(requests).map((response) => visitor.result('payment_burst', response));
}

const payment = (source, destination, amount) => ({ sourceAccountId: source, destinationAccountId: destination, amount, currency: 'USD', description: 'Load test' });

export default function ({ sessions, shared }) {
    const visitor = new Visitor(sessions[__VU - 1]);
    const start = visitor.balances();
    // The smallest balance, because the fraud rules would hold large payments.
    const [third, first, second] = visitor.checking().sort((a, b) => start[a] - start[b]);

    // Eight times the same request.
    const before = visitor.balances();
    const same = burst(visitor, Array(8).fill(payment(first, second, '10.00')), Array(8).fill(shared));
    const ids = new Set(same.filter((r) => r.status < 300).map((r) => r.json().id));
    expect(ids.size === 1, 'duplicate_payment', `${ids.size} payments for one key`);
    expect(same.filter((r) => r.status === 201).length <= 1, 'duplicate_payment', 'Two requests created a payment');
    const after = visitor.balances();
    expect(Math.abs(before[first] - after[first] - 10) < 0.001, 'duplicate_posting', `${before[first]} became ${after[first]}`);

    // The same key with other contents is refused.
    const [conflict] = burst(visitor, [payment(first, second, '11.00')], [shared]);
    expect(conflict.status === 409, 'key_conflict', String(conflict.status));

    // The quota allows ten payments at once, and then one every two seconds.
    sleep(20);

    // Four payments of which the balance of the account is enough for two.
    const amount = Math.floor(before[third] * 40) / 100;
    const four = burst(visitor, Array(4).fill(payment(third, first, amount.toFixed(2))), [1, 2, 3, 4].map(() => crypto.randomUUID()));
    const completed = four.filter((r) => r.status === 201).length;
    expect(four.every((r) => r.status === 201 || r.status === 422), 'not_decided', four.map((r) => r.status).join(' '));
    const rest = visitor.balances()[third];
    expect(completed <= 2 && rest >= 0, 'overspent', `${completed} of 4 payments, balance ${rest}`);
    expect(Math.abs(before[third] - completed * amount - rest) < 0.001, 'overspent', `${before[third]} - ${completed} x ${amount} is not ${rest}`);
}
