# Frontend architecture

The frontend is a single-page application. It has no server of its own and stores no financial data. The
services behind the [API gateway](../architecture/api-gateway.md) calculate every number that it shows.

```mermaid
flowchart LR
    G["Session gate"] -->|"workspace is ready"| P["Pages and dialogs"]
    G --> W["Welcome page"]
    P --> Q["TanStack Query"]
    Q --> A["API functions of a feature"]
    A --> C["API client"]
    C -->|"HTTP"| GW["api-gateway"]
    G --> C
    C --> S["Schemas"]
    P --> F["Submission of a payment"]
    F --> A
    F --> SS[("sessionStorage")]
```

## Structure

```text
frontend/
├── e2e/              Browser tests
└── src/
    ├── api/          Client, errors and access for all requests
    ├── app/          Layout, navigation, routes and theme
    ├── components/
    │   ├── ui/       shadcn/ui components, adapted to the design
    │   ├── shared/   Parts that several features use
    │   ├── charts/
    │   └── tables/
    ├── features/     One folder per area: pages, queries, rules and tests
    ├── hooks/
    ├── lib/          Money, dates and text
    ├── styles/       Design tokens
    └── test/         Fake gateway for all tests
```

A feature may use the data and components of another one, for example `payments` the names from `accounts`.
Everything in `components`, `hooks` and `lib` knows no feature.

## Pages

Without a workspace, every address leads to the welcome page. The
[session gate](../../frontend/src/features/session/SessionGate.tsx) decides that, and the dashboard is loaded
only after it. With a workspace:

| Address           | Shows                                                              | Can change                      |
| ----------------- | ------------------------------------------------------------------ | ------------------------------- |
| `/`               | Key figures, chart, status distribution and recent payments        | New payment                     |
| `/accounts`       | Search, filters and balances                                       | New customer and account        |
| `/accounts/:id`   | Balance, details and payments of one account                       | New payment                     |
| `/payments`       | Search and filters for all payments                                | New payment                     |
| `/payments/:id`   | Details, recorded history and refunds                              | Refund                          |
| `/ledger`         | The entries of an account and both sides of each transaction       | Nothing                         |
| `/fraud`          | Decisions, triggered rules and alerts                              | Nothing                         |
| `/reconciliation` | The latest result of the comparison with the ledger                | Nothing                         |
| `/notifications`  | What customers would be told                                       | Mark as read                    |
| `/simulations`    | The scenarios of the [Simulation Lab](../architecture/simulation-lab.md) and recent runs | Start a run |
| `/simulations/:scenario` | One scenario. `?run=` shows a run, `?view=recording` its recording and `?tab=` one of the other tabs | Start a run |

Each page is loaded when it is first opened. A defect of one page shows an error there and leaves the
navigation usable.

## Where state lives

| State                               | Place                | Why                                                         |
| ----------------------------------- | -------------------- | ----------------------------------------------------------- |
| Data of the services                | TanStack Query       | In memory only, and gone after a reload                     |
| Filters, page and date range        | The address          | A list can be reloaded, bookmarked and returned to          |
| Which simulation run and tab is shown | The address        | A reload shows the same run and cannot start another one    |
| The step and speed of a replay      | The diagram          | It is only a way to look at a run, and gone after a reload  |
| A form                              | The form             | Nobody else needs it                                        |
| A payment or refund without an answer | `sessionStorage`   | It has to [survive a reload](api-integration.md#payments-and-refunds) |
| The chosen theme                    | `localStorage`       | It applies to the next visit                                |
| The session                          | An `HttpOnly` cookie | No script can read it                                       |
| Its CSRF token                       | Memory               | It is asked for again after a reload                        |
| Which workspace a tab showed         | `sessionStorage`     | To explain after a reload that the demo has ended. It opens nothing |

## Freshness

| Data                                   | Read again                                                   |
| -------------------------------------- | ------------------------------------------------------------ |
| Figures and charts of the overview     | Every 60 seconds                                             |
| Recent payments of the overview        | Every 30 seconds                                             |
| Number of unread notifications         | Every 60 seconds                                             |
| A payment in progress                  | After 1, 2, 4 and 8 seconds, then every 15 seconds, for about 10 minutes |
| A simulation in progress               | Every second for half a minute, then every 3 and 5 seconds, for about 15 minutes |
| The session                            | Every 60 seconds, and when the window gets the focus. This does not extend it |
| Everything else                        | When a page is opened or the window gets the focus, if it is older than 15 seconds |
| Names of accounts                      | Rarely, because they hardly change                           |
| Transactions of the ledger             | Never, because they cannot change                            |

All of this pauses while the tab is hidden. After a payment or refund, everything that it can affect is read
again at once.

## Money

A JavaScript number cannot hold every amount exactly. Therefore:

- The client turns decimal numbers in answers into text **before** JavaScript parses them.
- Sums and comparisons use whole cents as `BigInt`.
- Amounts are sent as text, such as `"200.00"`.
- Only the position of a point in a chart uses a number. Its label comes from the exact text.

## Dates

Services store UTC. The page shows the time zone of the browser and asks for periods that begin at its
midnight, so a day with a clock change has 23 or 25 hours. The date range includes both of its days.

## How the overview calculates

| Figure         | Calculation                                                                            |
| -------------- | -------------------------------------------------------------------------------------- |
| Net volume     | `netProcessedAmount`: completed payments minus refunds                                 |
| Payments       | `totalPayments`: all payments that were created in the period, whatever became of them |
| In review      | `fraudReviewPayments` + `manualReviewPayments`                                         |
| Refunded       | `totalRefundedAmount`                                                                  |
| Payment status | The same statistics in five groups that contain every payment once                    |

- They come from the [statistics](../api/payment-service.md#statistics) of the payment service, and never
  from adding up the rows of a list.
- The comparison is with the same number of days before. If the last day is not over, the period before
  ends at the same time of day. Otherwise, every morning would look like a decline.
- If there were no payments before, no percentage is possible. The card then shows another figure of the same
  period: the volume before refunds, the success rate, the share in review, or the number of refunded payments. The
  chart leaves out the period before.
- The chart shows both periods day by day, or hour by hour for a single day. It ends at the present.
- If all payments of a longer period lie within three days and there were none before, the chart shows these days
  by the hour. "Daily" switches back. For up to seven days, "Hourly" can be chosen. The hours come from the same
  statistics, and the text above the chart names the days. The figures in the cards always cover the whole period.
- A refund counts on the day of the original payment, because that is how the service defines it. "In
  review" is about the current state.
- "Declined" contains the statuses `REJECTED` and `FAILED`.

## Simulations

- The page shows what the account service reports, and calculates no result of its own. Sums and differences of balances
  are calculated from amounts of the ledger. If one of them is missing, the result is "Unavailable".
- `scenarios.ts` explains a scenario: problem, solution, pattern and links to the documents. Names, amounts and
  expectations come from the service.
- Each click gets one idempotency key, which is kept until there is an answer. So double clicks and repeated requests
  lead to one run.
- Live transactions, controlled failures and recordings have labels with different words, icons and colours. The schema
  of a recording refuses a run that does not call itself recorded.

### Diagrams

```mermaid
flowchart LR
    RUN["Run<br/>recorded steps, requests, balances"] --> READ["readFrames"]
    FLOW["Flow of the scenario<br/>nodes, links, what each step means"] --> READ
    READ --> FRAMES["One frame for each step"]
    FRAMES -->|"live: the last one"| DRAW["FlowDiagram"]
    FRAMES -->|"replay: one after the other"| DRAW
```

- A `Flow` in `flow/scenarios` names the nodes and links of a scenario and says what a recorded step changes in them. It
  contains no result. A node without evidence stays grey.
- `readFrames` turns a run into frames. The live view, the replay and a recording use the same function, so they cannot
  tell different stories.
- `useReplay` only counts through the frames. It knows neither the API nor the run, and its timer exists only while it
  plays.
- `geometry.ts` calculates positions in pixels for the width that is there. Below 620 pixels, the diagram runs from top
  to bottom. Text is never scaled. There is no library for diagrams.
- For screen readers, a diagram is a picture with the result as its description, followed by a list of its steps.

## Known limitations

- A workspace belongs to a browser. Nobody can continue it on another computer.
- The time left is a calculation of the browser. If it is wrong, the gateway still ends the session in time.
- The wallet of a new account opens [on its own](../adr/025-automatic-wallets.md) and is empty. No page can deposit money.
  The account can pay after it has received a payment.
- Accounts from before the automatic wallets need the
  [ledger API](../api/ledger-service.md#create-their-ledger-wallets).
- Only USD exists.
- Held payments are visible, but deciding about them needs the
  [local operator tools](../api/operator-review.md).
- A payment without an answer is remembered in its tab. If the tab is closed, look for it in the list.
- A search finds names of customers and complete references. It does not search descriptions.
- There is no live connection, so changes made elsewhere appear with the next refresh.
