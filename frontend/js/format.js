// Value helpers shared by the replay, drawings and result view. No DOM.

// Compact JSON with a space after commas, so [1,2] reads as [1, 2].
export function formatValue(v) {
  if (v === undefined) return '—';
  if (Array.isArray(v)) return `[${v.map(formatValue).join(', ')}]`;
  if (v && typeof v === 'object') {
    return `{${Object.entries(v).map(([k, x]) => `${JSON.stringify(k)}: ${formatValue(x)}`).join(', ')}}`;
  }
  return JSON.stringify(v) ?? String(v);
}

// Colour band for a 0-100 quality score.
export const scoreTone = (score) => (score >= 80 ? 'good' : score >= 50 ? 'warn' : 'bad');

// Equality of JSON values, ignoring dict key order (as the backend's RunComparer does).
// `tolerance` is how far two numbers may be apart and still count as equal.
export function sameValue(a, b, tolerance = 0) {
  if (a === b) return true;
  if (typeof a === 'number' && typeof b === 'number') return Math.abs(a - b) <= tolerance;
  if (!a || !b || typeof a !== 'object' || typeof b !== 'object' || Array.isArray(a) !== Array.isArray(b)) return false;
  const keys = Object.keys(a);
  return keys.length === Object.keys(b).length && keys.every((k) => Object.hasOwn(b, k) && sameValue(a[k], b[k], tolerance));
}
