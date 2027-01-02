# PayEngine frontend

The web application of [PayEngine](../README.md). A visitor launches a demo and gets a temporary workspace.
There, the application shows accounts, payments, the ledger, fraud screening, reconciliation and
notifications, and it makes and refunds payments. The [Simulation Lab](../docs/architecture/simulation-lab.md) shows
how PayEngine handles repeated requests, fraud and failures. All money is virtual.

It talks to the API gateway and to nothing else.

![The welcome page](../docs/frontend/images/welcome-light.png)

![The overview in the light theme](../docs/frontend/images/overview-light.png)

## Start

You need Node.js 22.22.2 or later, and a running gateway with the services behind it. The
[development guide](../docs/development.md) explains how to start them.

```bash
cd frontend
npm ci
npm run dev
```

Open <http://localhost:5173> and choose "Launch Interactive Demo". The services then prepare a workspace with
accounts and payments, which takes a few seconds.

"Open it" below the buttons leads to the development workspace of this computer, with everything that was
there before. The gateway offers it only with
[`LOCAL_DEVELOPMENT_ACCESS=true`](../docs/api/demo-sessions.md#development-access), and only to this computer.
It is empty at first, until you create the [demo data](../docs/frontend/demo-data.md).

## Commands

| Command               | What it does                                                                                                  |
| --------------------- | ------------------------------------------------------------------------------------------------------------- |
| `npm run dev`         | Starts the development server                                                                                 |
| `npm run build`       | Creates the production build in `dist/`                                                                       |
| `npm run preview`     | Serves the production build on port 5173                                                                      |
| `npm run lint`        | Checks the code with ESLint and its format with Prettier                                                      |
| `npm run format`      | Formats all files                                                                                             |
| `npm run typecheck`   | Checks the types of the application, the tests and the configuration                                          |
| `npm test`            | Runs the unit and component tests                                                                             |
| `npm run e2e`         | Tests the production build in Chromium and Firefox. No backend is needed                                      |
| `npm run e2e:backend` | Tests against real services in a [separate environment](../docs/frontend/testing.md#tests-with-real-services) |
| `npm run screenshots` | Renews the pictures in the documentation                                                                      |

The browsers for the last three need one download: `npx playwright install chromium firefox`. Playwright
removes browsers that no installed version uses any more. If another project on your computer has an older
Playwright, set `PLAYWRIGHT_SKIP_BROWSER_GC=1` for this command.

## Configuration

| Variable          | Default                 | Meaning                                                       |
| ----------------- | ----------------------- | ------------------------------------------------------------- |
| `API_GATEWAY_URL` | `http://localhost:8080` | Where `npm run dev` and `npm run preview` pass requests on to |

The application itself has no settings. It finds the API at its own address under `/api`, because the
[session cookie](../docs/architecture/demo-workspaces.md) needs that. A server has to do the same as the
development server: deliver the files of `dist/`, and pass `/api` on to the gateway.

A variable that starts with `VITE_` would become a part of the JavaScript that every visitor can read.
**Never put a password or a key into one.**

## Technology

| Area        | Libraries                                                                            |
| ----------- | ------------------------------------------------------------------------------------ |
| Application | React 19.3, TypeScript 6.0, Vite 8.4, React Router 8.5                               |
| Data        | TanStack Query 5.109, TanStack Table 9.3, Zod 4.6                                    |
| Forms       | React Hook Form 7.94                                                                 |
| Appearance  | Tailwind CSS 4.3, shadcn/ui on Radix UI 1.10, Lucide icons, Inter, Motion 15, Sonner |
| Charts      | Recharts 3.11                                                                        |
| Tests       | Vitest 5.1, Testing Library, axe-core 4.14, Playwright 1.66                          |

`package-lock.json` has the exact versions.

## Read on

- [Architecture](../docs/frontend/frontend-architecture.md)
- [Design system](../docs/frontend/design-system.md)
- [API integration](../docs/frontend/api-integration.md)
- [Demo data](../docs/frontend/demo-data.md)
- [Testing](../docs/frontend/testing.md)
