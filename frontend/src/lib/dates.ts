export const LOCALE = 'en-US';

const day = new Intl.DateTimeFormat(LOCALE, { month: 'short', day: 'numeric' });
const dayAndYear = new Intl.DateTimeFormat(LOCALE, { month: 'short', day: 'numeric', year: 'numeric' });
const time = new Intl.DateTimeFormat(LOCALE, { hour: 'numeric', minute: '2-digit' });
const hour = new Intl.DateTimeFormat(LOCALE, { hour: 'numeric' });
const dateAndTime = new Intl.DateTimeFormat(LOCALE, { dateStyle: 'medium', timeStyle: 'short' });
const precise = new Intl.DateTimeFormat(LOCALE, {
  hour: 'numeric',
  minute: '2-digit',
  second: '2-digit',
  fractionalSecondDigits: 3,
});
const exact = new Intl.DateTimeFormat(LOCALE, { dateStyle: 'medium', timeStyle: 'long' });

type Time = Date | string;

const toDate = (value: Time) => (typeof value === 'string' ? new Date(value) : value);

/** "Dec 30", or with the year if it is not the current one. */
export function formatDay(value: Time, now = new Date()): string {
  const date = toDate(value);
  return (date.getFullYear() === now.getFullYear() ? day : dayAndYear).format(date);
}

export const formatTime = (value: Time) => time.format(toDate(value));
export const formatHour = (value: Time) => hour.format(toDate(value));
export const formatDateTime = (value: Time) => dateAndTime.format(toDate(value));

/** With seconds and time zone, for a place where the exact moment matters. */
export const formatExactTime = (value: Time) => exact.format(toDate(value));

/** "3:45:12.345 PM", for the order of events that follow each other quickly. */
export const formatPreciseTime = (value: Time) => precise.format(toDate(value));

export function startOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate());
}

/** Moves by calendar days, which are not always 24 hours long. */
export function addDays(date: Date, days: number): Date {
  const result = new Date(date);
  result.setDate(result.getDate() + days);
  return result;
}

/** "2026-12-30" in local time, which is what a date field contains. */
export function toDateInput(date: Date): string {
  const pad = (value: number, length: number) => String(value).padStart(length, '0');
  return `${pad(date.getFullYear(), 4)}-${pad(date.getMonth() + 1, 2)}-${pad(date.getDate(), 2)}`;
}

/** The beginning of the day, or null if the text is not a real date. */
export function fromDateInput(text: string | null | undefined): Date | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text ?? '');
  if (!match) {
    return null;
  }
  const date = new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3]));
  return toDateInput(date) === text ? date : null;
}
