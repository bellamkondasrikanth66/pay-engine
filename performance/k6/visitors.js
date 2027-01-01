// Test 4: complete visits, from the start of the demo to its end, in workspaces that must stay separate.
import { sleep } from 'k6';
import { Visitor, dashboard, expect, pick } from './lib/visitor.js';
import { handleSummary, options as define, outcomes } from './lib/report.js';

export { handleSummary };

const visitors = Number(__ENV.VISITORS || 5);
const scenarios = ['duplicate-payment', 'concurrent-payments', 'insufficient-balance', 'payment-refund', 'financial-integrity'];

export const options = define(['launch', 'summary', 'timeline', 'payments', 'accounts', 'balances', 'payment', 'fraud_summary', 'notifications', 'entries'], {
    scenarios: { visits: { executor: 'per-vu-iterations', vus: visitors, iterations: Number(__ENV.VISITS || 2), maxDuration: '5m' } },
}, outcomes('COMPLETED', 'FRAUD_REVIEW'));

const think = () => sleep(0.5 + Math.random());

export default function () {
    const visitor = new Visitor();
    if (!visitor.launch()) return;
    visitor.getAll(Object.values(dashboard()));
    think();
    visitor.get('accounts', '/accounts?size=20');
    const before = visitor.balances();
    think();
    const [source, destination] = visitor.checking();
    const { id, outcome, response } = visitor.pay(source, destination, '20.00');
    expect(['COMPLETED', 'FRAUD_REVIEW'].includes(outcome), 'payment_not_completed', `${response.status} ${outcome}`);
    const after = visitor.balances();
    expect(Math.abs(before[source] - after[source] - 20) < 0.001, 'balance', 'Another amount than 20.00 was debited');
    think();
    visitor.get('entries', `/ledger/accounts/${source}/entries?size=20`);
    visitor.getAll([dashboard().fraud, ['fraud_alerts', '/fraud/alerts?size=20']]);
    think();
    visitor.simulate(pick(scenarios));
    visitor.getAll([['notifications', '/notifications?size=20'], ['payments', '/payments?size=20']]);

    // Another visitor asks for the same records by their IDs, which nobody could guess.
    const stranger = new Visitor();
    if (stranger.launch()) {
        for (const path of [`/payments/${id}`, `/accounts/${source}`, `/ledger/accounts/${source}/balance`, `/ledger/accounts/${source}/entries`]) {
            const foreign = stranger.get('foreign_record', path);
            expect(foreign.status === 404, 'workspace_isolation', `${foreign.status} for a record of another visitor`);
        }
        const theirs = stranger.accounts.map((account) => account.id);
        expect(!visitor.accounts.some((account) => theirs.includes(account.id)), 'workspace_isolation', 'Two visitors share an account');
        stranger.exit();
    }
    visitor.exit();
}
