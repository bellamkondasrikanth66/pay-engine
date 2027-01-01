// A visitor as the browser is one: a session cookie, a CSRF token and every quota of the gateway.
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

// Fixed on purpose, so that no test can ever reach the development environment.
const API = 'http://localhost:18080/api/v1';

const requests = new Counter('api_requests');
const payments = new Counter('payments');
const problems = new Counter('problems');
const workspaceReady = new Trend('workspace_ready', true);
const paymentAnswer = new Trend('payment_answer', true);
const paymentFinished = new Trend('payment_finished', true);
const simulationFinished = new Trend('simulation_finished', true);

/** Every response belongs to exactly one of these groups. Only the last three are problems. */
function classify(response) {
    if (response.status >= 200 && response.status < 400) return 'successful';
    if (response.status === 429) return 'rate_limited';
    if (response.status === 0) return response.error_code === 1050 ? 'timeout' : 'connection';
    return response.status >= 500 ? 'server_error' : 'refused';
}

/** Something that must not happen, whatever the load is. It fails the whole test. */
export function problem(kind, details) {
    problems.add(1, { kind });
    console.error(`${kind}: ${details}`);
}

export function expect(condition, kind, details) {
    if (!condition) problem(kind, details);
    return condition;
}

export class Visitor {
    constructor(session = {}) {
        Object.assign(this, session);
    }

    params(name, headers = {}) {
        const all = { Accept: 'application/json', ...headers };
        if (this.cookie) all.Cookie = this.cookie;
        if (this.csrf) all['X-CSRF-Token'] = this.csrf;
        if (this.generation) all['X-Workspace-Generation'] = String(this.generation);
        // The cookie is sent above. An empty jar keeps k6 from mixing up visitors of the same virtual user.
        return { headers: all, tags: { name }, timeout: '30s', jar: new http.CookieJar() };
    }

    result(name, response) {
        const outcome = classify(response);
        requests.add(1, { outcome, name });
        if (outcome === 'server_error' || outcome === 'timeout' || outcome === 'connection') {
            console.warn(`${name}: ${response.status} ${response.error || String(response.body).slice(0, 200)}`);
        }
        return response;
    }

    get(name, path) {
        return this.result(name, http.get(API + path, this.params(name)));
    }

    /** What a page loads at the same time. */
    getAll(pages) {
        const responses = http.batch(pages.map(([name, path]) => ['GET', API + path, null, this.params(name)]));
        return responses.map((response, i) => this.result(pages[i][0], response));
    }

    post(name, path, body, headers) {
        const params = this.params(name, body === null ? headers : { 'Content-Type': 'application/json', ...headers });
        return this.result(name, http.post(API + path, body === null ? null : JSON.stringify(body), params));
    }

    remember(response) {
        const session = response.json();
        this.csrf = session.csrfToken;
        this.generation = session.generation;
        return session;
    }

    /** Starts a demo and waits until its workspace can be used. */
    launch() {
        const started = Date.now();
        const response = this.post('launch', '/demo/sessions', null, { 'Idempotency-Key': crypto.randomUUID() });
        if (response.status >= 300 || response.status === 0) return false;
        const [name, [cookie]] = Object.entries(response.cookies)[0];
        this.cookie = `${name}=${cookie.value}`;
        let session = this.remember(response);
        while (session.status === 'PREPARING' && Date.now() - started < 120000) {
            sleep(0.5);
            const answer = this.get('session', '/demo/sessions/current');
            if (answer.status === 200) session = this.remember(answer);
        }
        if (!expect(session.status === 'READY', 'workspace_not_ready', session.status)) return false;
        workspaceReady.add(Date.now() - started);
        this.accounts = this.get('accounts', '/accounts?size=100').json().content.map(({ id, accountType }) => ({ id, accountType }));
        return true;
    }

    exit() {
        http.del(`${API}/demo/sessions/current`, null, this.params('exit'));
    }

    checking() {
        return this.accounts.filter((account) => account.accountType === 'CHECKING').map((account) => account.id);
    }

    balances() {
        const ids = this.accounts.map((account) => `accountId=${account.id}`).join('&');
        const response = this.get('balances', `/ledger/balances?${ids}`);
        return response.status === 200 ? Object.fromEntries(response.json().map((one) => [one.accountId, one.balance])) : {};
    }

    /**
     * Sends money, and follows the payment until it has its final status. Two durations are measured: until
     * the answer, and until the result is known. They are the same unless the payment needs recovery.
     */
    pay(source, destination, amount, { key = crypto.randomUUID(), name = 'payment', limit = 60 } = {}) {
        const started = Date.now();
        const body = { sourceAccountId: source, destinationAccountId: destination, amount, currency: 'USD', description: 'Load test' };
        const response = this.post(name, '/payments', body, { 'Idempotency-Key': key });
        const payment = response.status > 0 && response.status !== 429 && response.status < 500 ? response.json() : {};
        // A repetition is answered with 200. It is not another payment.
        const created = response.status === 201 || response.status === 202;
        if (created) paymentAnswer.add(response.timings.duration);
        let status = payment.status;
        while (response.status === 202 && !isDecided(status) && Date.now() - started < limit * 1000) {
            sleep(1);
            const answer = this.get('payment_status', `/payments/${payment.id}`);
            if (answer.status === 200) status = answer.json().status;
        }
        const outcome = response.status < 300 && status ? status : payment.code || classify(response);
        payments.add(1, { outcome: response.status === 200 ? 'repeated' : outcome });
        if (created && outcome === 'COMPLETED') paymentFinished.add(Date.now() - started);
        return { response, id: payment.id, outcome };
    }

    /** Starts one scenario and waits for its result. */
    simulate(scenario, limit = 90) {
        const started = Date.now();
        let response = this.post('simulation_start', `/simulations/${scenario}/runs`, {}, { 'Idempotency-Key': crypto.randomUUID() });
        if (response.status !== 202) return { started: false, code: response.status === 0 ? 'timeout' : response.json().code };
        const { id } = response.json();
        let run = {};
        while (Date.now() - started < limit * 1000) {
            sleep(0.7);
            response = this.get('simulation_run', `/simulation-runs/${id}`);
            if (response.status === 200) run = response.json();
            if (['PASSED', 'FAILED', 'INCONCLUSIVE'].includes(run.status)) break;
        }
        if (expect(run.status === 'PASSED', 'simulation_not_passed', `${scenario} ${run.status} ${run.problem || ''}`)) {
            simulationFinished.add(run.durationMs, { scenario });
        }
        return { started: true, run };
    }
}

/** A held payment is decided too: it waits for an operator and not for the system. */
function isDecided(status) {
    return ['COMPLETED', 'REJECTED', 'FAILED', 'FRAUD_REVIEW', 'MANUAL_REVIEW', 'REFUNDED'].includes(status);
}

/** The sessions of all virtual users are prepared first, so a test measures only what it is about. */
export function launchAll(count) {
    return Array.from({ length: count }, () => {
        const visitor = new Visitor();
        if (!visitor.launch()) throw new Error('A workspace could not be prepared');
        return { ...visitor };
    });
}

export function exitAll(sessions) {
    sessions.forEach((session) => new Visitor(session).exit());
}

/** Waits for the rest of a period, as a visitor who works at a steady pace. */
export function pace(started, seconds) {
    sleep(Math.max(0, seconds - (Date.now() - started) / 1000));
}

export const pick = (list) => list[Math.floor(Math.random() * list.length)];

const day = 86400000;

export function dashboard() {
    const from = encodeURIComponent(new Date(Date.now() - 6 * day).toISOString());
    const to = encodeURIComponent(new Date().toISOString());
    return {
        summary: ['summary', `/payments/summary?from=${from}&to=${to}`],
        timeline: ['timeline', `/payments/timeline?from=${from}&to=${to}&interval=DAY&timeZone=UTC`],
        recent: ['payments', '/payments?size=10'],
        fraud: ['fraud_summary', '/fraud/summary'],
        reconciliation: ['reconciliation_summary', '/reconciliation/summary'],
        unread: ['notification_summary', '/notifications/summary'],
    };
}
