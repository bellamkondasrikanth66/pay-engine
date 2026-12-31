/** Pages are counted from 1 in an address and from 0 in the services. */
export function readPage(params: URLSearchParams): number {
  const page = params.get('page') ?? '';
  return /^\d{1,6}$/.test(page) ? Math.max(0, Number(page) - 1) : 0;
}
