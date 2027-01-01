# Grafana dashboards

Six dashboards are in the folder *PayEngine*. They come from files in
[`infrastructure/observability/grafana`](../../infrastructure/observability/grafana) and cannot be changed in the
browser. Each panel has a description behind its *i*.

| Dashboard                 | Question                                                                       |
| ------------------------- | ------------------------------------------------------------------------------ |
| System Overview           | Does everything work, and how quickly does it answer?                          |
| Payments and Ledger       | What happens to payments, and does something wait for recovery?                |
| Fraud and Reconciliation  | Which decisions were made, and do payments and ledger agree?                   |
| Kafka and Events          | Do events arrive, and how late?                                                |
| JVM and Database          | Which service needs memory, threads or connections?                            |
| Visitors and Simulations  | Is there room for visitors, and do the simulations pass?                       |

![System Overview](images/dashboard-overview.png)

## How to read them

- **Green means as intended, yellow means look at it, red means act.** Numbers without a judgement are black.
- **"No data" is not zero.** A service did not answer, or the event in question has never happened since its start.
- **A dashed red line** marks a critical alert.
- **Refused payments are not errors.** *Payments by result* separates rejected payments, which are decisions, from
  failed ones.
- **Failures on purpose are separate.** *Failures with and without a cause in the Simulation Lab* shows both.
- **Findings of the reconciliation are all visible.** Inconclusive and accepted ones have their own numbers, and only
  confirmed discrepancies are red.
- **Heap is not memory.** *JVM and Database* shows what Java objects need. The process needs about twice as much. On a
  Mac, Java cannot report that number, so the panel is empty there.

## Payments and Ledger

![Payments and Ledger](images/dashboard-payments.png)

## Fraud and Reconciliation

![Fraud and Reconciliation](images/dashboard-fraud.png)

## Kafka and Events

![Kafka and Events](images/dashboard-events.png)

## JVM and Database

![JVM and Database](images/dashboard-jvm.png)

## Visitors and Simulations

![Visitors and Simulations](images/dashboard-visitors.png)

All pictures were taken while the [performance tests](../performance/methodology.md) ran in an isolated environment with
made-up data.
