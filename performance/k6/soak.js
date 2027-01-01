// Test 8: a mixture of everything for 12 minutes, with visitors who come and go.
import { Visitor, dashboard, expect, pace } from './lib/visitor.js';
import { handleSummary, options as define, outcomes } from './lib/report.js';

export { handleSummary };

const visitors = Number(__ENV.VISITORS || 4);
const scenarios = ['duplicate-payment', 'payment-refund', 'financial-integrity', 'lost-response', 'concurrent-payments'];

export const options = define(['summary', 'payments', 'accounts', 'balances', 'notifications', 'payment'], {
    scenarios: { soak: { executor: 'constant-vus', vus: visitors, duration: __ENV.DURATION || '12m', gracefulStop: '90s' } },
}, outcomes('COMPLETED', 'FRAUD_REVIEW'));

/** One visit of about three minutes. */
export default function () {
    const visitor = new Visitor();
    if (!visitor.launch()) return;
    const accounts = visitor.checking();
    for (let round = 0; round < 32; round++) {
        const started = Date.now();
        const { summary, timeline, recent, fraud, unread } = dashboard();
        visitor.getAll(round % 4 === 0 ? [summary, timeline, recent, fraud, unread] : [recent, unread]);
        visitor.getAll([['accounts', '/accounts?size=20'], ['notifications', '/notifications?size=20']]);
        visitor.balances();
        const source = accounts[round % accounts.length];
        const { outcome, response } = visitor.pay(source, accounts[(round + 1) % accounts.length], '5.00');
        expect(['COMPLETED', 'FRAUD_REVIEW'].includes(outcome), 'payment_not_completed', `${response.status} ${outcome}`);
        if (round % 8 === 4) {
            const run = visitor.simulate(scenarios[(round / 8 + __VU + __ITER) % scenarios.length | 0]);
            expect(run.started, 'simulation_refused', run.code);
        }
        pace(started, 5);
    }
    visitor.exit();
}
