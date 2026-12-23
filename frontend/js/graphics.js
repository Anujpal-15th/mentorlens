// Illustrations shared by the pages: two runs, the student's (red, top) and the correct one (green).
import { svg } from './ui.js';

const line = (side, d) => svg('path', { class: `line line-${side}`, d, pathLength: 100 });
const pair = (yours, correct) => [line('yours', yours), line('correct', correct)];
const straight = () => pair('M24 54H176', 'M24 66H176');

const DRAWINGS = {
  empty: () => pair('M24 54H64', 'M24 66H64'),
  // Faint track under a segment that travels along it.
  waiting: () => [svg('g', { class: 'track' }, straight()), ...straight()],
  error: () => [line('yours', 'M24 54H86M114 54H176'), line('correct', 'M24 66H176')],
  offline: () => pair('M24 54H86M114 54H176', 'M24 66H86M114 66H176'),
  locked: () => [
    ...pair('M24 54H88M112 54C136 54 140 34 176 34', 'M24 66H88M112 66C136 66 140 86 176 86'),
    svg('path', { class: 'lock', d: 'M93 52v-5a7 7 0 0 1 14 0v5M88 52h24v20H88z' }),
    svg('path', { class: 'lock', d: 'M100 60v4' }),
  ],
  done: () => [
    ...pair('M24 54H48C68 54 68 34 96 34S124 54 144 54H176', 'M24 66H48C68 66 68 86 96 86S124 66 144 66H176'),
    svg('circle', { class: 'ring', cx: 152, cy: 60, r: 11 }),
  ],
};

export function illustration(name) {
  return svg('svg', {
    class: `illustration illustration-${name}`, viewBox: '0 0 200 120', fill: 'none',
    'aria-hidden': 'true', focusable: 'false',
  }, DRAWINGS[name]?.());
}
