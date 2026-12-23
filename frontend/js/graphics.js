// Illustrations shared by the pages. Stub: agent 9 draws the real ones.
import { svg } from './ui.js';

export function illustration(name) {
  return svg('svg', { class: `illustration illustration-${name}`, viewBox: '0 0 200 120', 'aria-hidden': 'true', focusable: 'false' });
}
