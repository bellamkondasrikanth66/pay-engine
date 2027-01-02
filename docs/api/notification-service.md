# Notification service API

The notification service tells customers what happened to their payments and refunds. It
creates notifications from [payment events](../architecture/kafka-event-contracts.md), and
clients can only read them and mark them as read.

**All notifications are simulated.** Nothing is sent to an email address, a phone or any
external service.

- **Base URL:** `http://localhost:8085`
- **Swagger UI:** <http://localhost:8085/swagger-ui.html>
- **OpenAPI:** <http://localhost:8085/v3/api-docs>

| Method  | Path                                         | Purpose                             |
| ------- | -------------------------------------------- | ----------------------------------- |
| `GET`   | `/api/v1/notifications`                      | List notifications                  |
| `GET`   | `/api/v1/notifications/accounts/{accountId}` | List one account's notifications    |
| `GET`   | `/api/v1/notifications/{id}`                 | Get a notification                  |
| `PATCH` | `/api/v1/notifications/{id}/read`            | Mark a notification as read         |
| `GET`   | `/api/v1/notifications/summary`              | Calculate statistics                |

Each request needs the [secret of a service that may use the endpoint](../adr/027-authenticated-service-calls.md). In local
development, requests from the same computer are accepted without one (`LOCAL_DEVELOPMENT_ACCESS=true`).

## Try it

Start Kafka and the account, ledger, payment and notification services as described in the
[README](../../README.md#getting-started). Then follow the
[payment guide](payment-service.md#try-it) up to and including *Pay*, and continue in the same
shell.

### Read notifications

Notifications usually appear within about two seconds:

```bash
NOTIFICATIONS=http://localhost:8085/api/v1/notifications

curl -s "$NOTIFICATIONS/accounts/$ALICE" | jq
curl -s "$NOTIFICATIONS/accounts/$BOB" | jq -r '.content[].message'
```

```json
{
  "content": [
    {
      "id": "0d4d43b8-4a63-4f7c-9c8a-4f1f2a86f0b5",
      "eventId": "0f8fad5b-d9cb-469f-a165-708672895002",
      "accountId": "29c2b9ad-f251-457c-8912-faa5583060cd",
      "paymentId": "a4163029-84d7-40d9-87d8-2ff1bc58f4e0",
      "refundId": null,
      "type": "PAYMENT_COMPLETED",
      "channel": "IN_APP",
      "title": "Payment completed",
      "message": "Your payment of $200.00 was completed. Reference: PAY-89SSPQTHPF1A.",
      "status": "DELIVERED",
      "occurredAt": "2026-12-30T01:34:12.009860Z",
      "createdAt": "2026-12-30T01:34:13.120411Z",
      "readAt": null
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

`occurredAt` is when the payment changed, and `createdAt` is when the notification was stored.
They differ more after an outage.

### Mark as read

```bash
ID=$(curl -s "$NOTIFICATIONS/accounts/$ALICE" | jq -r '.content[0].id')
curl -s -X PATCH "$NOTIFICATIONS/$ID/read" | jq '{status, readAt}'
```

Repeating the request changes nothing and returns the first `readAt`.

### Filter and count

```bash
curl -s "$NOTIFICATIONS?read=false&type=PAYMENT_RECEIVED&size=5" | jq '.totalElements'
curl -s "$NOTIFICATIONS/summary?accountId=$ALICE" | jq
```

| Parameter    | Meaning                                                         | Default          |
| ------------ | --------------------------------------------------------------- | ---------------- |
| `accountId`  | Only this account. Not for the path that already names one      | All              |
| `read`       | `true` or `false`                                               | Both             |
| `type`       | One of the types below                                          | All              |
| `from`, `to` | Creation time in UTC. `from` is included and `to` is not         | No limit         |
| `page`       | Starts at 0                                                     | `0`              |
| `size`       | 1 to 100                                                        | `20`             |
| `sort`       | `createdAt` or `occurredAt`, with `,asc` or `,desc`             | `createdAt,desc` |

Notifications with the same time are ordered by ID, so pages never overlap. The summary
accepts `accountId`, `from` and `to`.

An account without notifications has an empty list. The service does not know whether an
account exists, because it does not ask the account service.

## Types

| Type                    | Told to   | Caused by                |
| ----------------------- | --------- | ------------------------ |
| `PAYMENT_COMPLETED`     | Payer     | `PAYMENT_COMPLETED`      |
| `PAYMENT_RECEIVED`      | Recipient | `PAYMENT_COMPLETED`      |
| `PAYMENT_REJECTED`      | Payer     | `PAYMENT_REJECTED`       |
| `PAYMENT_FAILED`        | Payer     | `PAYMENT_FAILED`         |
| `PAYMENT_UNDER_REVIEW`  | Payer     | `PAYMENT_MANUAL_REVIEW`  |
| `PAYMENT_HELD_FOR_REVIEW` | Payer   | `PAYMENT_FRAUD_REVIEW`   |
| `PAYMENT_REVIEW_APPROVED` | Payer   | `PAYMENT_REVIEW_APPROVED` |
| `PAYMENT_REVIEW_REJECTED` | Payer   | `PAYMENT_REVIEW_REJECTED` |
| `REFUND_RECEIVED`       | Payer     | `REFUND_COMPLETED`       |
| `REFUND_ISSUED`         | Recipient | `REFUND_COMPLETED`       |
| `REFUND_REJECTED`       | Payer     | `REFUND_REJECTED`        |
| `REFUND_FAILED`         | Payer     | `REFUND_FAILED`          |
| `REFUND_UNDER_REVIEW`   | Payer     | `REFUND_MANUAL_REVIEW`   |

*Payer* and *recipient* refer to the original payment. A recipient is told only about money
that arrived or was returned. A payment that the fraud screening declined leads to an ordinary
`PAYMENT_REJECTED`. Messages contain the amount and the payment reference but not
the reason for a rejection, because it could reveal something about the other account.

`PAYMENT_REVIEW_APPROVED` says only that the payment passed its review. That it was completed is a
separate notification, which follows once the ledger has confirmed the transfer. A payment that was
rejected in a review leads to one notification and not also to a `PAYMENT_REJECTED`.

Other events, such as `PAYMENT_INITIATED`, lead to no notification.

## Channels

`NOTIFICATION_CHANNELS` lists the channels, separated by commas. Each notification is stored
once for each of them.

| Channel           | Behaviour                                                |
| ----------------- | -------------------------------------------------------- |
| `IN_APP`          | The default. Clients read it through this API            |
| `EMAIL_SIMULATED` | Stores the text of an email. Nothing is sent             |
| `SMS_SIMULATED`   | Stores the text of a text message. Nothing is sent       |

The status `DELIVERED` means that the notification is stored and can be read here.

## Errors

Errors use the [problem detail](https://www.rfc-editor.org/rfc/rfc9457) format:

```json
{
  "title": "Invalid request",
  "status": 400,
  "detail": "One or more fields are invalid.",
  "instance": "/api/v1/notifications",
  "code": "INVALID_NOTIFICATION_REQUEST",
  "errors": [{ "field": "size", "message": "must be less than or equal to 100" }],
  "timestamp": "2026-12-30T01:40:00Z"
}
```

| Status | `code`                         | Meaning                                    |
| ------ | ------------------------------ | ------------------------------------------ |
| 400    | `INVALID_NOTIFICATION_REQUEST` | A parameter is invalid. See `errors`       |
| 404    | `NOTIFICATION_NOT_FOUND`       | The notification does not exist            |
| 500    | `INTERNAL_ERROR`               | An unexpected error occurred               |

Every response has an `X-Correlation-Id` header, which also appears in the logs.
