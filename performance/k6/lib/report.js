// What every test has in common: no unexpected answer, and a summary that says how many samples it has.

/** @param names the requests whose latency is reported one by one */
export function options(names, rest, extra = {}) {
    const thresholds = {
        problems: ['count==0'],
        'api_requests{outcome:server_error}': ['count==0'],
        'api_requests{outcome:timeout}': ['count==0'],
        'api_requests{outcome:connection}': ['count==0'],
        ...extra,
    };
    // A threshold that always holds makes k6 report the values of one tag.
    for (const outcome of ['successful', 'refused', 'rate_limited']) {
        thresholds[`api_requests{outcome:${outcome}}`] = ['count>=0'];
    }
    for (const name of names) thresholds[`http_req_duration{name:${name}}`] = ['max>=0'];
    return {
        thresholds,
        summaryTrendStats: ['count', 'avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
        discardResponseBodies: false,
        setupTimeout: '5m',
        teardownTimeout: '1m',
        ...rest,
    };
}

export function outcomes(...names) {
    return Object.fromEntries(names.map((name) => [`payments{outcome:${name}}`, ['count>=0']]));
}

/** At least five samples have to be above a percentile. Otherwise it would describe single requests. */
const ENOUGH = { 'p(90)': 50, 'p(95)': 100, 'p(99)': 500 };

const shown = (ms) => (ms === undefined ? '-' : ms < 10 ? ms.toFixed(1) : Math.round(ms).toString());

export function handleSummary(data) {
    const result = { test: __ENV.TEST, options: __ENV.SETTINGS || '', seconds: data.state.testRunDurationMs / 1000, latency: {}, counts: {} };
    for (const [name, metric] of Object.entries(data.metrics)) {
        const { values } = metric;
        if (metric.type === 'trend' && values.count > 0) {
            const row = { count: values.count };
            for (const key of ['med', 'p(90)', 'p(95)', 'p(99)', 'max']) {
                if (!ENOUGH[key] || values.count >= ENOUGH[key]) row[key] = Math.round(values[key] * 10) / 10;
            }
            result.latency[name.replace(/^http_req_duration\{name:(.*)\}$/, '$1')] = row;
        } else if (metric.type === 'counter') {
            result.counts[name] = { count: values.count, perSecond: Math.round(values.rate * 100) / 100 };
        }
    }
    const skip = /^http_req_|^iteration|^group|^data_/;
    const lines = [`${result.test} ${result.options} (${Math.round(result.seconds)} s)`, ''];
    for (const [name, one] of Object.entries(result.counts).sort()) {
        if (!skip.test(name)) lines.push(`  ${name.padEnd(42)} ${String(one.count).padStart(7)}  ${one.perSecond}/s`);
    }
    lines.push('', `  ${'milliseconds'.padEnd(30)} ${['samples', 'P50', 'P90', 'P95', 'P99', 'max'].map((h) => h.padStart(8)).join('')}`);
    for (const [name, one] of Object.entries(result.latency).sort()) {
        if (skip.test(name) && name !== 'http_req_duration') continue;
        const cells = [one.count, shown(one.med), shown(one['p(90)']), shown(one['p(95)']), shown(one['p(99)']), shown(one.max)];
        lines.push(`  ${(name === 'http_req_duration' ? 'all requests' : name).padEnd(30)} ${cells.map((c) => String(c).padStart(8)).join('')}`);
    }
    const failed = Object.entries(data.metrics).filter(([, m]) => Object.values(m.thresholds || {}).some((t) => !t.ok));
    // Without a complete iteration the test has stopped early and proves nothing.
    const complete = (data.metrics.iterations || { values: { count: 0 } }).values.count > 0;
    result.passed = complete && failed.length === 0;
    lines.push('', result.passed ? '  No unexpected answer' : `  FAILED: ${complete ? failed.map(([name]) => name).join(', ') : 'the test did not run'}`, '');
    return { stdout: `${lines.join('\n')}\n`, [`${__ENV.OUT}/summary.json`]: JSON.stringify(result, null, 2) };
}
