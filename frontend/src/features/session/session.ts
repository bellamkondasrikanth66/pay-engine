import { type QueryClient, queryOptions } from '@tanstack/react-query';
import { toast } from 'sonner';

import { changeAccess } from '@/api/access';
import type { Answer } from '@/api/client';
import { ApiError } from '@/api/errors';

import {
  endSession,
  extendSession,
  getSession,
  launchSession,
  resetSession,
  type SessionAnswer,
} from './api';
import { DEVELOPMENT, readShownWorkspace, rememberShownWorkspace } from './browserState';
import { tellOtherTabs } from './tabs';

export type VisitorSession = {
  kind: 'visitor';
  status: 'PREPARING' | 'READY' | 'FAILED';
  stage: string | undefined;
  workspace: string;
  /** When it ends without the visitor, and when it ends in any case. Both by the clock of this computer. */
  expiresAt: number;
  endsAt: number;
};

export type Session =
  | { kind: 'none'; developmentAccess: boolean; ended: 'expired' | 'left' | null }
  | { kind: 'development'; workspace: string }
  | VisitorSession;

const PREPARING_INTERVAL_MS = 700;

/** Often enough to notice that the session has ended elsewhere. Asking does not extend it. */
const WATCHING_INTERVAL_MS = 60_000;

const sessionKey = ['session'] as const;

export const sessionQuery = queryOptions({
  queryKey: sessionKey,
  queryFn: async ({ client, signal }) => adopt(client, await getSession(signal)),
  staleTime: 0,
  gcTime: Infinity,
  refetchOnWindowFocus: 'always',
  refetchInterval: ({ state }) => {
    if (state.data?.kind !== 'visitor') {
      return false;
    }
    return state.data.status === 'PREPARING' ? PREPARING_INTERVAL_MS : WATCHING_INTERVAL_MS;
  },
});

/** Makes the answer count for this tab, before anything is shown that belongs to the session. */
function adopt(client: QueryClient, answer: SessionAnswer): Session {
  const session = interpret(client, answer);
  const workspace = session.kind === 'none' ? null : session.workspace;
  const shown = client.getQueryData<Session>(sessionKey);
  if (shown && shown.kind !== 'none' && shown.workspace !== workspace) {
    forgetWorkspace(client);
  }
  rememberShownWorkspace(workspace);
  if (session.kind === 'development') {
    changeAccess({ workspace, readHeaders: { 'X-Development-Access': 'true' } });
  } else if (answer.status === 'NONE') {
    changeAccess({ workspace });
  } else {
    changeAccess({
      workspace,
      readHeaders: { 'X-Workspace-Generation': String(answer.generation) },
      writeHeaders: { 'X-CSRF-Token': answer.csrfToken },
    });
  }
  return session;
}

function interpret(client: QueryClient, answer: SessionAnswer): Session {
  const { developmentAccess } = answer;
  const remembered = readShownWorkspace();
  if (remembered === DEVELOPMENT && developmentAccess) {
    return { kind: 'development', workspace: DEVELOPMENT };
  }
  if (answer.status === 'NONE') {
    const before = client.getQueryData<Session>(sessionKey);
    const reason = before?.kind === 'none' ? before.ended : null;
    return {
      kind: 'none',
      developmentAccess,
      ended: remembered !== null && remembered !== DEVELOPMENT ? 'expired' : reason,
    };
  }
  const ahead = Date.now() - Date.parse(answer.serverTime);
  return {
    kind: 'visitor',
    status: answer.status,
    stage: answer.stage,
    // A reset keeps the end of the session, and another session has another end.
    workspace: `${answer.endsAt}/${answer.generation}`,
    expiresAt: Date.parse(answer.expiresAt) + ahead,
    endsAt: Date.parse(answer.endsAt) + ahead,
  };
}

/** Removes everything that was loaded from a workspace. The theme does not belong to one. */
function forgetWorkspace(client: QueryClient) {
  client.removeQueries({ predicate: ({ queryKey }) => queryKey[0] !== sessionKey[0] });
  client.getMutationCache().clear();
  toast.dismiss();
}

async function change(client: QueryClient, request: Promise<Answer<SessionAnswer>>): Promise<void> {
  const { data } = await request;
  // An answer that was on its way before would show the old state again.
  await client.cancelQueries({ queryKey: sessionKey });
  client.setQueryData<Session>(sessionKey, adopt(client, data));
  tellOtherTabs('changed');
}

export function reloadSession(client: QueryClient): Promise<void> {
  return client.invalidateQueries({ queryKey: sessionKey });
}

/** The key stays the same until the visitor has a workspace, also after an answer that got lost. */
let launchKey: string | null = null;

let launching: Promise<void> | null = null;

/** A second click joins the launch of the first one. */
export function launchDemo(client: QueryClient): Promise<void> {
  launching ??= launch(client).finally(() => (launching = null));
  return launching;
}

async function launch(client: QueryClient): Promise<void> {
  if (client.getQueryData<Session>(sessionKey)?.kind === 'visitor') {
    return; // The first click was faster than the page.
  }
  launchKey ??= crypto.randomUUID();
  try {
    await change(client, launchSession(launchKey));
  } catch (error) {
    if (!(error instanceof ApiError && error.code === 'LAUNCH_OUTDATED')) {
      throw error;
    }
    // The workspace of the earlier attempt has ended in the meantime.
    launchKey = crypto.randomUUID();
    await change(client, launchSession(launchKey));
  }
  launchKey = null;
}

export const extendDemo = (client: QueryClient) => change(client, extendSession());

export const resetDemo = (client: QueryClient) => change(client, resetSession());

export async function exitDemo(client: QueryClient): Promise<void> {
  try {
    await endSession();
  } catch (error) {
    if (!(error instanceof ApiError && error.status === 401)) {
      throw error;
    }
  }
  await showEnd(client, 'left');
  tellOtherTabs('ended');
}

/** Leaves the workspace in this tab. The server decides on its own when a session ends. */
export async function showEnd(client: QueryClient, ended: 'expired' | 'left'): Promise<void> {
  await client.cancelQueries({ queryKey: sessionKey });
  const shown = client.getQueryData<Session>(sessionKey);
  if (shown === undefined || shown.kind === 'development') {
    return;
  }
  adopt(client, { status: 'NONE', developmentAccess: false });
  client.setQueryData<Session>(sessionKey, { kind: 'none', developmentAccess: false, ended });
  // Another tab may have continued the session a moment ago.
  void reloadSession(client);
}

/** Only this tab changes, and only on a computer whose gateway offers it. */
export async function openDevelopmentWorkspace(client: QueryClient): Promise<void> {
  rememberShownWorkspace(DEVELOPMENT);
  await reloadSession(client);
}

export async function leaveDevelopmentWorkspace(client: QueryClient): Promise<void> {
  rememberShownWorkspace(null);
  await reloadSession(client);
}
