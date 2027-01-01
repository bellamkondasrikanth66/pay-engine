import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';

/*
 * What the web server has to send with the page. `npm run preview` sends it too, so the browser tests
 * notice when the page needs something that this does not allow.
 */

/** The page starts with one small script of its own, which chooses the theme. Nothing else may be inline. */
const page = readFileSync(new URL('./index.html', import.meta.url), 'utf8');
const inlineScripts = [...page.matchAll(/<script>([\s\S]*?)<\/script>/gi)].map(
  ([, code = '']) => `'sha256-${createHash('sha256').update(code).digest('base64')}'`,
);

export const securityHeaders = {
  'Content-Security-Policy': [
    "default-src 'none'",
    `script-src 'self' ${inlineScripts.join(' ')}`,
    // Positions of menus, charts and animations are set as style attributes.
    "style-src 'self' 'unsafe-inline'",
    "img-src 'self' data:",
    "font-src 'self'",
    "connect-src 'self'",
    "base-uri 'none'",
    "form-action 'none'",
    "frame-ancestors 'none'",
  ].join('; '),
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
};
