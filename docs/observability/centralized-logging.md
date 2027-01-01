# Centralized logging

| Where                 | Format                                                                                      |
| --------------------- | ------------------------------------------------------------------------------------------- |
| Terminal              | Readable lines with the correlation ID. `LOG_FORMAT=ecs` changes them to JSON                |
| Files                 | JSON, with the Spring profile `observability`, in `LOG_DIRECTORY`                            |
| Loki                  | The same lines, collected by Grafana Alloy                                                   |

Alloy reads the files `*.json` in this one folder. It has no access to other files, other containers or Docker.

## Fields

```json
{
  "@timestamp": "2027-01-01T05:30:32.449Z",
  "log": {"level": "INFO", "logger": "com.payengine.payment.workflow.LedgerWorkflow"},
  "service": {"name": "payment-service"},
  "message": "Status changed",
  "correlationId": "c5e4d5c8-207b-4b93-9c0d-a72829af256c",
  "traceId": "b875214bee37df2fb821270c53bb2ffb",
  "spanId": "ccaf8309ccbb0456",
  "reference": "REF-PAFGNZAGPCMB",
  "previousStatus": "PROCESSING",
  "newStatus": "COMPLETED"
}
```

Some lines also have `operation`, `outcome`, `errorCode`, `durationMs` or `recoveryAttempt`. `reference` is the public
number of a payment or refund.

Background workers and Kafka consumers use the correlation ID of the work that they handle. It is set for one piece of
work and removed afterwards, so that the next one cannot inherit it.

## Searching

In Grafana, open *Explore* and choose Loki:

| Question                          | LogQL                                                                                     |
| --------------------------------- | ----------------------------------------------------------------------------------------- |
| One service                       | `{service="payment-service"}`                                                             |
| Warnings and errors               | `{job="payengine", level=~"WARN\|ERROR"}`                                                 |
| One request in all services       | `{job="payengine"} \|= "c5e4d5c8-207b-4b93-9c0d-a72829af256c"`                            |
| One trace                         | `{job="payengine"} \| json traceId="traceId" \| traceId="b875214bee37df2fb821270c53bb2ffb"` |
| Slow steps                        | `{service="payment-service"} \| json durationMs="durationMs" \| durationMs > 1000`         |

The correlation ID is in the response header `X-Correlation-ID`, and the frontend shows it with every error. Next to a
trace ID, Grafana has a button that opens the trace. In a trace, *Logs for this span* leads back.

![Log lines of one payment from six services](images/logs-search.png)

## Labels

Loki indexes only `job`, `service` and `level`. Each combination is a stream, so there are about 20. IDs stay in the
text, where a search finds them as well. As labels, each request would be a stream of its own.

## What is not in the logs

Names, email addresses, amounts, descriptions, account numbers, bodies, cookies and keys are not logged. As a second
protection, `LogMasking` replaces what looks like a secret before a line is written, in the terminal as well as in a
file: cookies, tokens, passwords, credentials in addresses and email addresses. `LogMaskingTest` checks it.

## Limits

| What                   | Limit                                                             |
| ---------------------- | ----------------------------------------------------------------- |
| One file               | 10 MB, then it is compressed                                      |
| Old files              | 2 days, and together at most 30 MB for each service               |
| Loki                   | 48 hours                                                          |

Alloy remembers how far it has read. After an interruption it continues there, unless the file was deleted meanwhile.

## Expected warnings

Two of them look worse than they are:

- `duplicate key value violates unique constraint "pk_payment_idempotency"`: two identical requests arrived at the same
  moment. The constraint is the protection, and the second request gets the result of the first one.
- `duplicate key value violates unique constraint "uq_ledger_accounts_external_account_id"`: the same, for opening a
  wallet.
