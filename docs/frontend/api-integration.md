# API integration

How the frontend uses the gateway. The [integration guide](../api/frontend-integration.md) describes the
contract itself.

## Requests

All requests go through [client.ts](../../frontend/src/api/client.ts). A lint rule forbids `fetch` anywhere
else. The API has the same address as the page, under `/api/v1`. During development, Vite passes these
requests on to the gateway.

| Property        | Reads                                      | Writes                                   |
| --------------- | ------------------------------------------ | ---------------------------------------- |
| Time limit      | 15 seconds                                 | 30 seconds, longer than that of the gateway |
| Repetition      | Up to 2, only if a later attempt can work  | **Never** without the user               |
| Correlation ID  | From the gateway                           | Chosen by the page, so a lost request can be found in the logs |

A [Zod](https://zod.dev) schema checks every answer. An answer that does not match is an error and is not
shown as if it were data. New fields and new statuses are accepted: an unknown status appears with its own
name.

## The session

The browser holds the [session of a visitor](../api/demo-sessions.md) in a cookie that no script can read. The
page only knows what each request has to repeat, and keeps it in memory:

| Header                         | With                                                           |
| ------------------------------ | -------------------------------------------------------------- |
| `X-Workspace-Generation`       | Every request, so that an old tab never gets data of a new workspace |
| `X-CSRF-Token`                 | Every request that changes something                           |
| `X-Development-Access: true`   | Everything, if this tab shows the development workspace        |

```mermaid
stateDiagram-v2
    [*] --> Welcome: no session
    [*] --> Dashboard: session found
    Welcome --> Preparing: Launch Interactive Demo
    Preparing --> Dashboard: status READY
    Preparing --> Failed: status FAILED
    Failed --> Preparing: Try again
    Dashboard --> Preparing: Reset Demo
    Dashboard --> Welcome: Exit Demo, or the session ends
```

- **Launching twice** leads to one workspace. All attempts use the same key until one of them succeeds.
- **The progress** is the stage that the backend reports. The page asks for it every 0.7 seconds.
- **Clicks and keys extend the session**, at most once a minute. Loading data never does. Two minutes before the
  end, a dialog asks whether to continue. Nobody can continue beyond the end of the two hours.
- **When the workspace changes**, the page gives up all running requests, deletes everything that was loaded
  and every payment that waits for its outcome, and only then shows the next workspace. An answer that arrives
  too late is thrown away. Nothing is sent again.
- **All tabs** share the cookie. A tab that resets or leaves tells the others through a `BroadcastChannel`. A tab
  that missed it gets a `401` or `409` with its next request and asks for the state of the session.
- **The theme** stays, because it does not belong to a workspace.

The server decides about all of this. The page only follows, so changing it gives nobody more access.

## Endpoints

| Page            | Reads                                                                                     |
| --------------- | ----------------------------------------------------------------------------------------- |
| Overview        | `payments/summary` for both periods, `payments/timeline`, `payments`                      |
| Accounts        | `accounts`, `customers/{id}`, `ledger/balances`                                           |
| Payments        | `payments`, `payments/{id}` with `history` and `refunds`                                  |
| Ledger          | `ledger/accounts/{id}/entries`, `ledger/transactions/{id}`, `ledger/balances`             |
| Fraud Monitor   | `fraud/summary`, `fraud/alerts`                                                           |
| Reconciliation  | `reconciliation/summary`                                                                  |
| Notifications   | `notifications`, `notifications/summary`                                                  |
| Simulation Lab  | `simulations`, `simulations/{scenario}` with `recording`, `simulation-runs`, `simulation-runs/{id}` |
| All of them     | `demo/sessions/current`, once a minute                                                    |

Changes are `POST customers`, `POST accounts`, `POST payments`, `POST payments/{id}/refund`,
`PATCH notifications/{id}/read`, `POST simulations/{scenario}/runs` and those of the session. That is everything the page can change.

Payments contain account IDs. One more request, `accounts?id=…&id=…`, gets all names of a table. A page
needs 2 to 6 requests.

## Payments and refunds

The most important rule: **"nothing happened" and "nobody knows" are different answers**, and the second one
must never look like a failure.

```mermaid
stateDiagram-v2
    [*] --> Review: form is valid
    Review --> Sent: user confirms, key is stored
    Sent --> Stored: 200, 201, 202
    Sent --> Refused: rejected for good
    Sent --> NotSent: 429 or NOT_PERFORMED
    Sent --> Unknown: no answer or UNKNOWN
    NotSent --> Sent: same key
    Unknown --> Sent: same key
    Stored --> [*]
    Refused --> [*]
```

1. When the user confirms, the page creates an idempotency key. It stores the key and the exact request in
   `sessionStorage` **before** it sends anything.
2. While the request runs, the window cannot be closed and the button is disabled. A second click sends
   nothing.
3. The answer decides what the user sees:

| Outcome  | The user reads                               | What follows                                               |
| -------- | -------------------------------------------- | ---------------------------------------------------------- |
| Stored   | The status of the payment                    | The key is deleted. A payment in progress is followed      |
| Refused  | "Payment declined. No money was moved."      | The key is deleted. A new attempt gets a new one           |
| Invalid  | The errors in the form                       | The key is deleted                                         |
| Not sent | "The payment was not sent"                   | "Try again" uses the same key                              |
| Unknown  | "We could not confirm this payment yet."     | "Check payment" sends the same request with the same key   |

4. After a reload, a banner offers to check a payment that has no answer yet. The service recognises the
   key and returns the payment that exists, or makes it for the first time.
5. If an earlier attempt had no answer, a later `429` does not turn it into "not sent". The earlier one may
   still have worked.

A request that was stored is deleted as soon as its outcome is known or the workspace changes, and by the
browser when the tab is closed. Nothing else about payments is stored in the browser.

A refund works the same way, with a key of its own for each payment. Creating a customer or an account has
no idempotency key. If its answer is lost, the page asks the user to look at the list before trying again.

## Errors

| Situation                          | What the user sees                                                  |
| ---------------------------------- | ------------------------------------------------------------------- |
| One part of a page cannot be loaded | An error with "Try again" in this place. The rest keeps working    |
| A refresh fails                    | The earlier data stays                                              |
| A balance cannot be read           | "Not available", never $0.00                                        |
| A new account has no wallet yet    | "Opening wallet". The page asks again every 2 seconds for up to 10 minutes after the account was created |
| An account has no wallet           | "No wallet", and it cannot be chosen for a payment                  |
| The object does not exist          | "Payment not found", without "Try again"                            |
| A defect of the page               | An error page with the navigation                                   |
| All workspaces are in use          | "All demo workspaces are currently in use. Please try again shortly." |
| The session has ended              | The welcome page, with the reason                                   |
| A limit of the demo is reached     | The [explanation](../adr/032-demo-limits.md) of the service         |

Messages come from `detail` of the [error format](../api/frontend-integration.md#errors). Errors of requests
also show the correlation ID with a button that copies it.

## Rate limits

The gateway [limits](../api/api-gateway.md#rate-limits) reads and payments separately. After `429`, a read waits
for the seconds in `Retry-After` and is repeated, if that takes at most 10 seconds. For a payment, the
button counts down and the user decides. Somebody who opens many pages very quickly sees them load a moment
later.

## Not a part of the page

There are no accounts with a password, because a demo needs none. The page offers no reviews,
investigations or deposits, and it contains no credentials. The gateway would refuse all of this as well.
