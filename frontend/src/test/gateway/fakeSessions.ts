import type { FakeRequest, FakeResponse } from './fakeGateway';

const PATH = '/api/v1/demo/sessions';

const MINUTE = 60_000;

type FakeSession = {
  /** Stands for the cookie, the identity and the CSRF token of the session. */
  number: number;
  generation: number;
  status: 'PREPARING' | 'READY' | 'FAILED';
  expiresAt: number;
  endsAt: number;
};

/**
 * The visitor's session at the fake gateway. There is one visitor, so it needs no cookie. Tests
 * begin with a workspace that is ready, unless they are about the way there.
 */
export class FakeSessions {
  current: FakeSession | null = null;
  developmentAccess = false;
  /** What a new workspace goes through. Each time the page asks, the next stage has been reached. */
  stages: string[] = [];
  idleTimeout = 30 * MINUTE;
  lifetime = 120 * MINUTE;
  launches = 0;
  private remaining: string[] = [];
  private keys = new Map<string, number>();

  constructor() {
    this.start('READY');
  }

  start(status: FakeSession['status'] = this.stages.length > 0 ? 'PREPARING' : 'READY') {
    this.launches++;
    const now = Date.now();
    this.remaining = [...this.stages];
    this.current = {
      number: this.launches,
      generation: 1,
      status,
      expiresAt: now + this.idleTimeout,
      endsAt: now + this.lifetime + this.launches,
    };
  }

  /** The session ends on its own. */
  expire() {
    this.current = null;
  }

  /** Another tab has replaced the workspace. */
  replace() {
    if (this.current) {
      this.current.generation++;
      this.remaining = [...this.stages];
      this.current.status = this.remaining.length > 0 ? 'PREPARING' : 'READY';
    }
  }

  /** The checks before every request, in the order of the real gateway. */
  refuse({ method, path, headers }: FakeRequest): Refusal | null {
    if (path.startsWith(PATH) && !path.endsWith('/reset') && !path.endsWith('/extend')) {
      return null;
    }
    if (headers['x-development-access'] === 'true' && this.developmentAccess) {
      return null;
    }
    const session = this.current;
    if (!session) {
      return { status: 401, code: 'SESSION_REQUIRED', detail: 'The session has ended.' };
    }
    if (method !== 'GET' && headers['x-csrf-token'] !== token(session)) {
      return { status: 403, code: 'CSRF_TOKEN_INVALID', detail: 'The CSRF token is not valid.' };
    }
    if (path.startsWith(PATH)) {
      return null;
    }
    const generation = headers['x-workspace-generation'];
    if (generation === undefined ? method !== 'GET' : Number(generation) !== session.generation) {
      return { status: 409, code: 'WORKSPACE_REPLACED', detail: 'The demo was reset in the meantime.' };
    }
    return session.status === 'READY'
      ? null
      : { status: 409, code: 'WORKSPACE_NOT_READY', detail: 'The workspace is not ready.' };
  }

  handle({ method, path, headers }: FakeRequest): FakeResponse | null {
    switch (`${method} ${path}`) {
      case `POST ${PATH}`: {
        const key = headers['idempotency-key'] ?? '';
        if (!this.current && this.keys.get(key) === undefined) {
          this.start();
          this.keys.set(key, this.launches);
        }
        return this.describe();
      }
      case `GET ${PATH}/current`:
        if (this.current?.status === 'PREPARING') {
          this.remaining.shift();
          this.current.status = this.remaining.length > 0 ? 'PREPARING' : 'READY';
        }
        return this.describe();
      case `POST ${PATH}/current/extend`:
        if (this.current) {
          this.current.expiresAt = Math.min(Date.now() + this.idleTimeout, this.current.endsAt);
        }
        return this.describe();
      case `POST ${PATH}/current/reset`:
        if (Number(headers['x-workspace-generation']) === this.current?.generation) {
          this.replace();
        }
        return this.describe();
      case `DELETE ${PATH}/current`:
        this.current = null;
        return { status: 204 };
      default:
        return null;
    }
  }

  private describe(): FakeResponse {
    const { current: session, developmentAccess } = this;
    const serverTime = instant(Date.now());
    if (!session) {
      return { status: 200, body: { status: 'NONE', serverTime, developmentAccess } };
    }
    const { status, generation, expiresAt, endsAt } = session;
    return {
      status: 200,
      body: {
        status,
        ...(status === 'PREPARING' && { stage: this.remaining[0] }),
        generation,
        csrfToken: token(session),
        expiresAt: instant(expiresAt),
        endsAt: instant(endsAt),
        serverTime,
        developmentAccess,
      },
    };
  }
}

type Refusal = { status: number; code: string; detail: string };

const token = ({ number }: FakeSession) => `csrf-token-${number}`;

const instant = (time: number) => new Date(time).toISOString();
