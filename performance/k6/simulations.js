// Test 5: ACTIVE visitors who run simulations, and two others who only read and pay. With GROUP=3, each of
// them starts three in a row without a pause. SCENARIOS is a list separated by commas.
import { Visitor, exitAll, expect, launchAll, pace } from './lib/visitor.js';
import { handleSummary, options as define, outcomes } from './lib/report.js';

export { handleSummary };

const active = Number(__ENV.ACTIVE || 1);
const duration = __ENV.DURATION || '60s';
const group = Number(__ENV.GROUP || 1);
const scenarios = (__ENV.SCENARIOS || 'concurrent-payments,duplicate-payment,payment-refund,financial-integrity,insufficient-balance').split(',');

const executors = { others: { executor: 'constant-vus', vus: 2, duration, exec: 'others' } };
if (active > 0) {
    // One more than can run at once, if the limit of five is tested.
    executors.lab = { executor: 'constant-vus', vus: active, duration, gracefulStop: '60s', exec: 'lab' };
}

export const options = define(['payments', 'balances', 'payment', 'simulation_start'], { scenarios: executors }, outcomes('COMPLETED', 'FRAUD_REVIEW'));

export const setup = () => launchAll(2 + active);
export const teardown = exitAll;

export function others(sessions) {
    const visitor = new Visitor(sessions[(__VU - 1) % sessions.length]);
    const accounts = visitor.checking();
    const started = Date.now();
    visitor.getAll([['payments', '/payments?size=20']]);
    visitor.balances();
    if (__ITER % 2 === 0) {
        const turn = (__ITER / 2) % accounts.length;
        const { outcome, response } = visitor.pay(accounts[turn], accounts[(turn + 1) % accounts.length], '3.00');
        expect(['COMPLETED', 'FRAUD_REVIEW'].includes(outcome), 'payment_not_completed', `${response.status} ${outcome}`);
    }
    pace(started, 1.5);
}

export function lab(sessions) {
    const visitor = new Visitor(sessions[(__VU - 1) % sessions.length]);
    const started = Date.now();
    for (let run = 0; run < group; run++) {
        const { started: accepted, code } = visitor.simulate(scenarios[(__ITER * group + run + __VU) % scenarios.length]);
        if (!accepted) expect(['SIMULATION_CAPACITY_REACHED', 'RATE_LIMIT_EXCEEDED', 'DEMO_LIMIT_REACHED'].includes(code), 'simulation_refused', code);
    }
    // Each visitor may start ten within a minute.
    pace(started, 6.2 * group);
}
