# Testing the frontend

| Command, in `frontend/`   | Tests                                                          | Needs              |
| ------------------------- | -------------------------------------------------------------- | ------------------ |
| `npm test`                | Calculations and rules, and whole pages in a simulated browser | Nothing            |
| `npm run e2e`             | The production build in Chromium and Firefox                   | The two browsers   |
| [A script](#tests-with-real-services) | The production build with real services            | Docker and a JDK   |

Before the first browser test, run `npx playwright install chromium firefox`. If another project on your
computer has an older Playwright, set `PLAYWRIGHT_SKIP_BROWSER_GC=1`, because this command otherwise removes
that project's browsers.

`npm run lint` and `npm run typecheck` cover the tests as well.

## The fake gateway

The first two commands never send a request to a real address. A [fake gateway](../../frontend/src/test/gateway/fakeGateway.ts)
answers inside the test. It keeps accounts, payments, balances and idempotency keys in memory, so a payment
in a test changes the balance, the list and the statistics, and a repeated key returns the same payment. It
also has a session: a request without the CSRF token or for an old workspace is refused, as in reality.

A test can replace any endpoint, for example to lose the answer to a payment that was made:

```ts
gateway.on('POST', '/api/v1/payments', async (request): Promise<Answer> => {
  gateway.restore();
  await gateway.handle(request);
  return 'no-answer';
});
```

It is always 3:30 PM on December 30, 2026 in Chicago, so days, periods and amounts are the same everywhere.

The fake gateway is a copy of the contract and could be wrong. The tests with real services check that the
same pages work with the original.

## What is covered

| Area              | Examples                                                                                    |
| ----------------- | ------------------------------------------------------------------------------------------- |
| Money             | Exact amounts beyond the precision of a number, input such as `1,250.5`, fractions of a cent |
| Periods           | Time zones, clock changes, unfinished days, custom ranges                                   |
| Payments          | Validation, confirmation, double clicks, one key for all attempts, lost answers, reloads, `429` with a countdown, `503`, holds, rejections, polling |
| Refunds           | Reason, double clicks, lost answers, a recipient without enough money                       |
| Welcome page      | Texts, launch, double clicks, lost answers, all workspaces in use, progress, failed preparation |
| Sessions          | Reset, exit, warning, end, longest duration, extension by activity only, several tabs, late answers of an old workspace, no credentials in the storage |
| Simulation Lab    | Filter, confirmation, double clicks, lost answers, reload and back button, progress, pending recovery, failed and inconclusive runs, limits, recordings that are always marked, the end of a session, keyboard |
| Diagrams and replay | Every scenario with its real recorded steps, other results than the usual one, unknown and unavailable values, no success before the evidence, play, pause, speeds, single steps, no request and no timer during or after a replay |
| Overview          | Figures, comparison, other figures without one, hours for a short history, chart as a table, empty periods, failure of one part |
| Lists             | Search, filters, pages, the way back, phones                                                |
| Accounts          | No wallet, a wallet that is being opened, frozen, ledger unavailable, a customer whose account could not be created        |
| Reconciliation    | Undecided and acknowledged amounts stay apart, no all-clear without the service's own       |
| Security          | The [headers](../architecture/security.md#response-headers) of a real web server in every browser test, no added script, no request to other addresses |
| Themes            | System, choice, reload, other tabs, no flash                                                |
| Layout            | All pages at 1920, 1440, 1366, 1280, 1024, 768, 430, 390, 375, 360 and 320 pixels: nothing overflows, no amount is cut off |
| Accessibility     | axe-core on all pages and in dialogs in both themes, a payment with the keyboard alone, focus in the header and after dialogs |

## Tests with real services

These tests make permanent payments, so they never use the development environment. From the root of the
repository:

```bash
./scripts/test-frontend-with-services.sh
```

The script starts PostgreSQL, Kafka, Redis and all seven services on ports of their own, as a separate Compose
project with random passwords. It creates the [demo data](demo-data.md) twice to prove that the second time
adds nothing and that the expected notifications are unread, runs the tests in Chromium and removes the
environment with its volumes. This takes about five minutes and a few gigabytes of memory. After a failure,
it prints where the logs are.

| Tests | Workspace | What they check |
| ----- | --------- | --------------- |
| [workflows.spec.ts](../../frontend/e2e/backend/workflows.spec.ts) | Development workspace with the demo data | Pages, payments, refunds, lost answers, holds and new accounts |
| [visitors.spec.ts](../../frontend/e2e/backend/visitors.spec.ts) | Two visitors in browser contexts of their own | $25,000 each, nothing shared, the same idempotency key in both, reset in all tabs, exit, no data without a session |
| [simulations.spec.ts](../../frontend/e2e/backend/simulations.spec.ts) | Two visitors in browser contexts of their own | Both simulate at once, nothing shared, no own account changed, reload, recording, a failure and its recovery, reset during a run. A replay makes no payment, starts no run and changes no record. The diagrams of all ten scenarios agree with what the services have recorded |

`./scripts/test-deployment.sh browser` runs the tests for visitors and simulations against the
[containers](../deployment/testing.md) instead. They have no development workspace, so `workflows.spec.ts` is left out.

`npm run e2e:backend` alone runs the same tests against `E2E_GATEWAY_URL` and refuses port 8080. The fraud
rules are real too: they hold large daily totals, so every run needs new demo data.

## Pictures

`npm run screenshots` renews the pictures in `docs/frontend/images` and the one on the welcome page. They show
the data of the fake gateway. Those of the Simulation Lab show real runs instead, and
`SCREENSHOTS=1 ./scripts/test-frontend-with-services.sh` renews them. The picture on the welcome page is the complete overview in both themes. If its size
changes, change `width` and `height` in `DashboardPreview.tsx` too.

| Page | Picture |
| ---- | ------- |
| Welcome page | [light](images/welcome-light.png), [dark](images/welcome-dark.png), [phone](images/welcome-mobile.png) |
| Session | [menu](images/session-menu.png), [reset](images/session-reset.png), [warning](images/session-warning.png) |
| Overview | [light](images/overview-light.png), [dark](images/overview-dark.png), [phone](images/overview-mobile.png) |
| Accounts | [accounts](images/accounts.png) |
| Payments | [list](images/payments.png), [new payment](images/new-payment.png), [details](images/payment.png) |
| Ledger | [ledger](images/ledger.png) |
| Fraud Monitor | [fraud](images/fraud.png) |
| Reconciliation | [reconciliation](images/reconciliation.png) |
| Notifications | [notifications](images/notifications.png) |
| Simulation Lab | [light](images/simulation-light.png), [dark](images/simulation-dark.png), [preview of a scenario](images/simulation-preview.png) |
| A simulation | [in progress](images/simulation-live.png), [replay](images/simulation-replay.png), [execution details](images/simulation-details.png), [how it works](images/simulation-explanation.png), [recording](images/simulation-recording.png), [dark](images/simulation-result-dark.png), [phone](images/simulation-mobile.png) |
| All ten scenarios | [duplicate payment](images/simulation-duplicate-payment.png), [concurrent payments](images/simulation-concurrent-payments.png), [insufficient balance](images/simulation-insufficient-balance.png), [high-value payment](images/simulation-high-value-payment.png), [fraudulent payment](images/simulation-fraudulent-payment.png), [lost response](images/simulation-lost-response.png), [service outage](images/simulation-service-outage.png), [delayed notification](images/simulation-delayed-notification.png), [refund](images/simulation-payment-refund.png), [financial integrity](images/simulation-financial-integrity.png) |

## If something fails

| Symptom                                    | Cause                                                                            |
| ------------------------------------------ | -------------------------------------------------------------------------------- |
| `Executable doesn't exist`                 | The browsers are missing. Run `npx playwright install chromium firefox`          |
| `http://localhost:5173 is already used`    | The development server runs. Stop it, because the tests need its port            |
| A browser test fails                       | `npx playwright show-report` shows every step with a picture                     |
