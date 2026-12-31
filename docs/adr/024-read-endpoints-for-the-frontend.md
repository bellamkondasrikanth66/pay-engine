# ADR 024: Read endpoints for the frontend

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

The dashboard shows payments over time, the names of recipients and the balances of many accounts. The
services could not answer that efficiently:

- The payment statistics had no division into days. Loading every payment to add them up in the browser is
  slow, and adding up only the first page is wrong.
- Payments and accounts contain IDs and no names. A table with 20 payments would need up to 40 requests for
  accounts and 40 for customers, while a client may send
  [30 reads at once](../api/api-gateway.md#rate-limits).
- Each balance needed a request of its own.

## Decision

Each service answers more with the data that it already owns:

| Service | Addition                                                                                  |
| ------- | ----------------------------------------------------------------------------------------- |
| Payment | `GET /api/v1/payments/timeline`, and several values for the filters `status` and `accountId` |
| Account | `customerName` in accounts, and the filters `id` (up to 50) and `search`                  |
| Ledger  | `GET /api/v1/ledger/balances` for up to 50 accounts                                       |

- The browser combines the answers. No service asks another one for the sake of a page.
- All additions are read-only and limited in size. The two new paths are in the list of
  [approved endpoints](../api/api-gateway.md#approved-endpoints).
- The timeline uses the definitions of the payment statistics, so its intervals add up to them.
- The database calculates all amounts. The client decides only when a day begins.

## Alternatives considered

### A service for the frontend that combines all data

It would make the browser simpler. It would also be one more service to run, to secure and to keep in step
with six others, for three small gaps.

### Names in payments

The payment service would need copies of names that belong to the account service, and they would become
outdated. [ADR 003](003-service-database-ownership.md) keeps such data in one place.

### Raise the rate limits

Many small requests would stay slow, and the limits would protect less.

## Consequences

**Benefits**

- A page of payments needs one additional request for all names.
- The chart, the statistics and the list always use the same rules.

**Costs**

- Names appear shortly after the rest of a table.
- A search by name reads all customers. This is fast enough for a simulator and would need an index for
  large numbers of them.
- A refund changes the day on which the payment was created, because that is how the statistics work.
