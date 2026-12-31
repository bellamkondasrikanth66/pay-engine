import { useQueryClient } from '@tanstack/react-query';
import { createContext, use, useEffect, useState } from 'react';

import { onAccessLost } from '@/api/access';

import { extendDemo, reloadSession, type Session, showEnd } from './session';
import { onTabMessage } from './tabs';

/** What the header offers. The dialogs belong to the page and not to a menu, which closes. */
export type SessionControls = {
  session: Exclude<Session, { kind: 'none' }>;
  askForReset: () => void;
  exit: () => void;
};

export const SessionContext = createContext<SessionControls | null>(null);

export function useSessionControls(): SessionControls {
  const controls = use(SessionContext);
  if (!controls) {
    throw new Error('useSessionControls needs a SessionContext');
  }
  return controls;
}

/** Follows what other tabs do, and what the gateway says when it refuses a request. */
export function useSessionUpdates() {
  const client = useQueryClient();
  useEffect(() => {
    const stopRefusals = onAccessLost(() => void reloadSession(client));
    const stopMessages = onTabMessage((message) => {
      void (message === 'ended' ? showEnd(client, 'left') : reloadSession(client));
    });
    return () => {
      stopRefusals();
      stopMessages();
    };
  }, [client]);
}

const secondsUntil = (time: number) => Math.max(0, (time - Date.now()) / 1000);

/** The seconds until a time of this computer's clock. It also catches up after the computer slept. */
export function useSecondsUntil(time: number): number {
  const [state, setState] = useState(() => ({ time, left: secondsUntil(time) }));
  if (state.time !== time) {
    setState({ time, left: secondsUntil(time) });
  }
  useEffect(() => {
    const timer = window.setInterval(() => setState({ time, left: secondsUntil(time) }), 1000);
    return () => window.clearInterval(timer);
  }, [time]);
  return state.left;
}

const EXTENSION_INTERVAL_MS = 60_000;

/**
 * A visitor who clicks or types is still there. Requests alone prove nothing, because the pages also
 * load data on their own.
 */
export function useExtensionByActivity(active: boolean) {
  const client = useQueryClient();
  useEffect(() => {
    if (!active) {
      return;
    }
    let last = Date.now();
    const extend = () => {
      if (Date.now() - last >= EXTENSION_INTERVAL_MS) {
        last = Date.now();
        // If it fails, the next click tries again, and the warning comes in time.
        extendDemo(client).catch(() => undefined);
      }
    };
    window.addEventListener('pointerdown', extend);
    window.addEventListener('keydown', extend);
    return () => {
      window.removeEventListener('pointerdown', extend);
      window.removeEventListener('keydown', extend);
    };
  }, [active, client]);
}
