import { config } from 'zod';

// Otherwise zod tries whether it may generate code, which the security headers of the page forbid.
config({ jitless: true });

export * from 'zod';
