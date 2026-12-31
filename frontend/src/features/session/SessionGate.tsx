import { useQuery, useQueryClient } from '@tanstack/react-query';
import { lazy, Suspense, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router';
import { toast } from 'sonner';

import { ErrorState } from '@/components/shared/ErrorState';
import { LoadingPage } from '@/components/shared/LoadingSkeleton';

import { EntryHeader } from './EntryHeader';
import { ExpiryWarning } from './ExpiryWarning';
import { PreparationPage } from './PreparationPage';
import { ResetDialog } from './ResetDialog';
import { exitDemo, leaveDevelopmentWorkspace, type Session, sessionQuery } from './session';
import { describeDemoError } from './text';
import { SessionContext, useSessionUpdates } from './useSession';
import { WelcomePage } from './WelcomePage';

/** Somebody without a demo does not need it. */
const AppLayout = lazy(async () => ({
  default: (await import('@/app/layouts/AppLayout')).AppLayout,
}));

/** Decides what a visitor sees. This is for the visitor only: the gateway checks every request itself. */
export function SessionGate() {
  const { data: session, error, refetch, isFetching } = useQuery(sessionQuery);
  const { pathname } = useLocation();
  useSessionUpdates();
  useDashboardForNewWorkspace(session);

  if (!session) {
    return error ? (
      <>
        <EntryHeader />
        <main className="py-16">
          <title>PayEngine</title>
          <h1 className="sr-only">PayEngine</h1>
          <ErrorState
            title="PayEngine cannot be reached at the moment."
            error={error}
            onRetry={() => void refetch()}
            retrying={isFetching}
          />
        </main>
      </>
    ) : (
      <div role="status" aria-label="Loading" className="h-dvh" />
    );
  }
  const ready = session.kind === 'development' || (session.kind === 'visitor' && session.status === 'READY');
  if (!ready && pathname !== '/') {
    return <Navigate to="/" replace />;
  }
  if (session.kind === 'none') {
    return <WelcomePage session={session} />;
  }
  if (!ready) {
    return <PreparationPage session={session as Extract<Session, { kind: 'visitor' }>} />;
  }
  // With another key, nothing of the previous workspace can stay on the screen.
  return <Workspace key={session.workspace} session={session} />;
}

function Workspace({ session }: { session: Exclude<Session, { kind: 'none' }> }) {
  const client = useQueryClient();
  const [resetting, setResetting] = useState(false);
  const leaving = useRef(false);

  const controls = useMemo(() => {
    async function exit() {
      if (leaving.current) {
        return;
      }
      leaving.current = true;
      try {
        await (session.kind === 'visitor' ? exitDemo(client) : leaveDevelopmentWorkspace(client));
      } catch (error) {
        toast.error(describeDemoError(error, 'ended'));
      }
      leaving.current = false;
    }
    return { session, askForReset: () => setResetting(true), exit: () => void exit() };
  }, [client, session]);

  return (
    <SessionContext value={controls}>
      <Suspense fallback={<LoadingPage />}>
        <AppLayout />
      </Suspense>
      {session.kind === 'visitor' && (
        <>
          <ResetDialog open={resetting} onClose={() => setResetting(false)} />
          <ExpiryWarning session={session} onExit={controls.exit} />
        </>
      )}
    </SessionContext>
  );
}

/** The address of a record from the previous workspace leads nowhere. This happens in all tabs. */
function useDashboardForNewWorkspace(session: Session | undefined) {
  const navigate = useNavigate();
  const shown = useRef<string | null>(null);
  const workspace = session && session.kind !== 'none' ? session.workspace : null;
  useLayoutEffect(() => {
    if (shown.current !== null && workspace !== null && shown.current !== workspace) {
      void navigate('/', { replace: true });
    }
    shown.current = workspace ?? shown.current;
  }, [navigate, workspace]);
}
