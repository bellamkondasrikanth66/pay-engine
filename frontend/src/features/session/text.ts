import { ApiError, describeError } from '@/api/errors';

export const REPOSITORY_URL = 'https://github.com/bellamkondasrikanth66/pay-engine';

/** In the order in which the backend works through them. */
export const STAGES = [
  { stage: 'REGISTRATION', text: 'Preparing your sandbox' },
  { stage: 'ACCOUNTS', text: 'Creating demo accounts' },
  { stage: 'BALANCES', text: 'Initializing virtual balances' },
  { stage: 'ACTIVITY', text: 'Preparing payment activity' },
  { stage: 'NOTIFICATIONS', text: 'Delivering notifications' },
] as const;

const minutes = (count: number) => (count === 1 ? '1 minute' : `${count} minutes`);

/** For the time that is left: "1 h 52 min", and "1:05" for the last minutes. */
export function formatTimeLeft(seconds: number): string {
  const whole = Math.max(0, Math.ceil(seconds));
  if (whole < 300) {
    return `${Math.floor(whole / 60)}:${String(whole % 60).padStart(2, '0')}`;
  }
  const hours = Math.floor(whole / 3600);
  const rest = `${Math.floor((whole % 3600) / 60)} min`;
  return hours > 0 ? `${hours} h ${rest}` : rest;
}

/** Why a demo could not be launched or reset, in words for a visitor. */
export function describeDemoError(
  error: unknown,
  action: 'launched' | 'reset' | 'continued' | 'ended',
): string {
  if (error instanceof ApiError) {
    if (error.code === 'DEMO_CAPACITY_REACHED') {
      return 'All demo workspaces are currently in use. Please try again shortly.';
    }
    if (error.isRateLimited) {
      const wait = minutes(Math.max(1, Math.ceil((error.retryAfter ?? 60) / 60)));
      return `The demo has been ${action} too often in a short time. Try again in ${wait}.`;
    }
    if (error.isTemporary) {
      return `The demo could not be ${action}, because PayEngine does not answer. Please try again.`;
    }
  }
  return `The demo could not be ${action}. ${describeError(error)}`;
}
