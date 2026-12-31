/** A string, which may contain anything, or a number with decimal places. */
const STRING_OR_DECIMAL = /"(?:[^"\\]|\\.)*"|-?\d+\.\d+(?:[eE][+-]?\d+)?/g;

/**
 * Reads JSON and keeps every number with decimal places as text. All amounts of the services have
 * two decimal places, so none of them ever becomes an inexact floating-point number.
 */
export function parseExactJson(text: string): unknown {
  return JSON.parse(
    text.replace(STRING_OR_DECIMAL, (token) => (token.startsWith('"') ? token : `"${token}"`)),
  );
}
