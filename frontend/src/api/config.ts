import * as z from 'zod';

const baseUrl = z
  .url({ protocol: /^https?$/ })
  .safeParse(import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080');

if (!baseUrl.success) {
  throw new Error('VITE_API_BASE_URL must be the address of the API gateway, such as http://localhost:8080.');
}

export const API_BASE_URL = baseUrl.data.replace(/\/$/, '');
