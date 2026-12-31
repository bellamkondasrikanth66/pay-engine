# Demo sessions

A page uses these endpoints of the [API gateway](api-gateway.md) to give an anonymous visitor a workspace.
[Demo workspaces](../architecture/demo-workspaces.md) explains what happens behind them.

| Method   | Path                                   | Purpose                                      | CSRF token |
| -------- | -------------------------------------- | -------------------------------------------- | ---------- |
| `POST`   | `/api/v1/demo/sessions`                | Launch a demo, or find the existing session  | No         |
| `GET`    | `/api/v1/demo/sessions/current`        | The state of the session                     | No         |
| `POST`   | `/api/v1/demo/sessions/current/extend` | Continue for another 30 minutes              | Yes        |
| `POST`   | `/api/v1/demo/sessions/current/reset`  | Replace the workspace with a new one         | Yes        |
| `DELETE` | `/api/v1/demo/sessions/current`        | Leave. Answers `204`                         | Yes        |

None of them has a request body. All except `DELETE` answer with the session:

```json
{
  "status": "PREPARING",
  "stage": "ACCOUNTS",
  "generation": 1,
  "csrfToken": "…",
  "expiresAt": "2026-12-31T18:30:00Z",
  "endsAt": "2026-12-31T20:00:00Z",
  "serverTime": "2026-12-31T18:00:00Z",
  "developmentAccess": false
}
```

| Field               | Meaning                                                                                   |
| ------------------- | ----------------------------------------------------------------------------------------- |
| `status`            | `NONE`, `PREPARING`, `READY` or `FAILED`. With `NONE` most other fields are missing       |
| `stage`             | While preparing: `REGISTRATION`, `ACCOUNTS`, `BALANCES`, `ACTIVITY` or `NOTIFICATIONS`    |
| `generation`        | Which workspace of this visitor it is. Every reset adds one                               |
| `csrfToken`         | Has to be repeated in the header `X-CSRF-Token`                                           |
| `expiresAt`         | When the session ends unless the visitor continues                                        |
| `endsAt`            | When it ends in any case                                                                  |
| `serverTime`        | For the time left, because the clock of the browser may be wrong                          |
| `developmentAccess` | Whether this computer may use the development workspace. Always `false` on a server       |

## Headers

| Header                   | Needed for                                                                              |
| ------------------------ | --------------------------------------------------------------------------------------- |
| `Idempotency-Key`        | A launch. A new random UUID for each launch, and the same one when it is repeated       |
| `X-CSRF-Token`           | Every `POST`, `PATCH` and `DELETE` of a visitor, except for a launch                    |
| `X-Workspace-Generation` | Every `POST` and `PATCH` of a visitor. With a `GET`, it is checked if it is there        |

The session itself is in a cookie that scripts cannot read. The browser sends it because the page and the API have the
same origin.

**Repeating is safe.** A launch with the same key finds the same workspace for five minutes. A reset that names an
old generation does not replace the new workspace. Asking for the state never extends the session.

## Errors

| Status | Code                        | Meaning for a page                                                         |
| ------ | --------------------------- | -------------------------------------------------------------------------- |
| `401`  | `SESSION_REQUIRED`          | There is no session any more. Show the welcome page                        |
| `403`  | `CSRF_TOKEN_INVALID`        | Load the session again. The request was not processed                      |
| `409`  | `WORKSPACE_REPLACED`        | Another tab has reset the demo. Load the session again                     |
| `409`  | `WORKSPACE_NOT_READY`       | Wait until the status is `READY`                                           |
| `409`  | `LAUNCH_OUTDATED`           | Launch with a new key                                                      |
| `409`  | `DEMO_LIMIT_REACHED`        | From a service: a [limit](../adr/032-demo-limits.md) of the demo is reached |
| `409`  | `WORKSPACE_ENDED`           | From a service: the workspace has just ended                               |
| `429`  | `RATE_LIMIT_EXCEEDED`       | Too many launches or resets. `Retry-After` says how long to wait           |
| `503`  | `DEMO_CAPACITY_REACHED`     | All workspaces are in use                                                  |
| `503`  | `SESSION_STORE_UNAVAILABLE` | Redis does not answer                                                      |

## Try it

```bash
curl -s -c cookies -X POST http://localhost:8080/api/v1/demo/sessions -H "Idempotency-Key: $(uuidgen | tr A-Z a-z)" | jq
curl -s -b cookies http://localhost:8080/api/v1/demo/sessions/current | jq
curl -s -b cookies http://localhost:8080/api/v1/accounts | jq '.content[].customerName'
```

Remove the file `cookies` afterwards, because it opens the session.

## Development access

With `LOCAL_DEVELOPMENT_ACCESS=true`, requests from the same computer can use the development workspace instead. They
need the header `X-Development-Access: true` and neither a cookie nor a CSRF token.
