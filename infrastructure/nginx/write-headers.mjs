// Prints the headers of the page as Nginx configuration. The browser tests of the frontend use the same
// source, so a page that works there also works here.
import { securityHeaders } from './frontend/security-headers.config.ts';

for (const [name, value] of Object.entries(securityHeaders)) {
  if (/["$\\\n]/.test(value)) {
    throw new Error(`${name} contains a character with a meaning for Nginx`);
  }
  console.log(`add_header ${name} "${value}" always;`);
}
