# Demo data

[seed-demo-data.sh](../../scripts/seed-demo-data.sh) creates five made-up customers with virtual money and 20
payments between them in the development workspace. It never runs on its own.

It has nothing to do with the workspaces of visitors. The services prepare those
[by themselves](../architecture/demo-workspaces.md), with $25,000.00 each.

> **It writes into the databases of the services that are running, and financial records cannot be deleted
> again.** Without `--apply`, it only explains itself.

## Run it

Start all services, the gateway and Kafka. Only the reconciliation service is optional. Then:

```bash
./scripts/seed-demo-data.sh            # explains what would be created
./scripts/seed-demo-data.sh --apply    # creates it
```

It needs `curl`, `jq` and `openssl`, and takes about half a minute. The ports come from `.env`. The host is
always `localhost`.

## What it creates

| Customer       | Address                           | Opening deposit | Balance afterwards |
| -------------- | --------------------------------- | --------------: | -----------------: |
| Alex Morgan    | `alex.morgan@demo.example.com`    |      $25,000.00 |         $25,485.81 |
| Olivia Bennett | `olivia.bennett@demo.example.com` |      $15,000.00 |         $19,049.74 |
| Ethan Parker   | `ethan.parker@demo.example.com`   |      $12,500.00 |         $11,142.40 |
| Sophia Carter  | `sophia.carter@demo.example.com`  |       $8,000.00 |          $5,944.50 |
| Noah Mitchell  | `noah.mitchell@demo.example.com`  |      $20,000.00 |         $18,877.55 |
| **Total**      |                                   |  **$80,500.00** |     **$80,500.00** |

Each one gets a checking account, a wallet and one deposit. Payments only move money between the five, so
the total stays the same.

| Result         | Payments | Why                                                                                  |
| -------------- | -------: | ------------------------------------------------------------------------------------ |
| `COMPLETED`    |       14 | $39.99 to $3,600.00                                                                  |
| `REFUNDED`     |        2 | $210.00 and $980.00                                                                  |
| `FRAUD_REVIEW` |        2 | $5,600.00 and $6,250.00. The default rules hold payments of $5,000 or more           |
| `REJECTED`     |        2 | $12,000.00 is above the limit for one payment, and $4,950.00 is more than Sophia has |

These are the results with the [default rules](../architecture/risk-scoring.md) and without other payments of
these accounts. The script sends ordinary payments and shows what the services decide. It changes no rule.
All payments have the time at which the script ran, so the chart shows a single day at first.

## Notifications

The payments and refunds lead to 40 notifications. The script marks 36 of them as read, so that a new environment starts with
four that are worth opening:

| For    | Unread notification                          |
| ------ | -------------------------------------------- |
| Olivia | Payment 12 was declined                      |
| Alex   | The refund of payment 16                     |
| Noah   | Payment 17 is held for review                |
| Olivia | Payment 20 has arrived                       |

They are real notifications of these payments. Only those of the demo payments are marked, and none of anybody
else.

## Why a second run is safe

| Step     | Stable identification                                                               |
| -------- | ----------------------------------------------------------------------------------- |
| Customer | The address. A person of the same name with another address is left alone            |
| Wallet   | An account has at most one                                                          |
| Deposit  | Reference and idempotency key are derived from the account ID                       |
| Payment  | The idempotency key is derived from its number and the account that pays            |
| Refund   | The same                                                                            |
| Notification | The payment and the kind. Marking one as read twice changes nothing             |

A second run gets the stored results of the first one and changes nothing. A run that was interrupted
continues where it stopped. If it stopped between a customer and the account, the customer stays without an
account, and a new one with the address `…+2@demo.example.com` takes its place.

## Proof of the funding

The script reads every deposit back from the journal of the ledger and compares account, type and amount.
Before and after, the ledger [recalculates](../api/ledger-service.md) all balances from its entries. The script
stops if they disagree. At the end, it prints how much this run deposited and what the five accounts hold.

It uses only the APIs. It never writes into a database, does not touch the balances of other accounts, and
sends its payments through the gateway like any other client. Wallets and deposits use the internal API of the
ledger on `localhost`, which the gateway does not offer.

## A separate environment

[test-frontend-with-services.sh](testing.md#tests-with-real-services) runs this script in an environment of its
own, which it removes afterwards. Your own data stays untouched.
