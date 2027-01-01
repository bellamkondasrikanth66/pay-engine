// Test 1: one visitor walks through the most important functions once.
import { Visitor, dashboard, expect } from './lib/visitor.js';
import { handleSummary, options as define } from './lib/report.js';

export { handleSummary };
export const options = define([], { vus: 1, iterations: 1 });

export default function () {
    const visitor = new Visitor();
    if (!visitor.launch()) return;
    for (const response of visitor.getAll(Object.values(dashboard()))) {
        expect(response.status === 200, 'dashboard', `${response.url} ${response.status}`);
    }
    const [source, destination] = visitor.checking();
    const before = visitor.balances();
    const { id, outcome, response } = visitor.pay(source, destination, '12.34');
    expect(outcome === 'COMPLETED', 'payment', `${response.status} ${outcome}`);
    expect(visitor.get('payment_status', `/payments/${id}`).json().status === 'COMPLETED', 'payment_status', id);
    const after = visitor.balances();
    expect(Math.abs(before[source] - after[source] - 12.34) < 0.001, 'balance', 'The source account was not debited');
    expect(Math.abs(after[destination] - before[destination] - 12.34) < 0.001, 'balance', 'The destination was not credited');
    visitor.exit();
    expect(visitor.get('after_exit', '/accounts').status === 401, 'exit', 'The session still works');
}
