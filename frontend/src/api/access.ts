/**
 * What this tab may use at the moment: the workspace of a demo visitor, the development workspace of
 * this computer, or nothing. It lives in memory only. The session itself is in a cookie that no
 * script can read.
 */
export type Access = {
  /** Tells the workspaces of this browser apart. It is neither a secret nor their real ID. */
  readonly workspace: string | null;
  readonly readHeaders: Record<string, string>;
  readonly writeHeaders: Record<string, string>;
  /** Aborted as soon as this tab uses another workspace, so that no old answer appears in the new one. */
  readonly signal: AbortSignal;
};

type Credentials = Pick<Access, 'workspace'> & Partial<Pick<Access, 'readHeaders' | 'writeHeaders'>>;

let controller = new AbortController();
let access: Access = create({ workspace: null });
let onLost: () => void = () => undefined;

export const currentAccess = (): Access => access;

/** Every request from now on uses the new workspace, and all requests to another one are given up. */
export function changeAccess(credentials: Credentials) {
  if (credentials.workspace !== access.workspace) {
    controller.abort();
    controller = new AbortController();
  }
  access = create(credentials);
}

function create({ workspace, readHeaders = {}, writeHeaders = {} }: Credentials): Access {
  return {
    workspace,
    readHeaders,
    writeHeaders: { ...readHeaders, ...writeHeaders },
    signal: controller.signal,
  };
}

/** The gateway no longer accepts what this tab uses. Only the session itself can tell what is wrong. */
const LOST = [
  'SESSION_REQUIRED',
  'CSRF_TOKEN_INVALID',
  'WORKSPACE_REPLACED',
  'WORKSPACE_NOT_READY',
  'WORKSPACE_ENDED',
];

export function reportRefusal(used: Access, code: string | null) {
  if (used.workspace === access.workspace && code !== null && LOST.includes(code)) {
    onLost();
  }
}

export function onAccessLost(listener: () => void): () => void {
  onLost = listener;
  return () => {
    onLost = () => undefined;
  };
}
