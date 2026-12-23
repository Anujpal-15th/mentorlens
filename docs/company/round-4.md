# Round 4: graphics and motion, 10 frontend and 10 backend agents

Requested by Anuj. Wave 1 is the frontend, wave 2 the backend. Each agent owns its own files.

## Design brief (every frontend agent)
**One idea: two runs that travel together, then part.** MentorLens finds the first step where a student's run leaves the correct one. Draw that everywhere it fits: two thin lines running side by side that split at one marked point. The student's line is red (`--bad`), the correct line is green (`--good`), and the split is a small ring in `--accent`. Do not add other mascots, blobs, stock icons or decorative gradients.

- **Colours:** only the tokens in `css/app.css`. Keep the light shell and the dark code panes. No new hues.
- **Type:** Inter for interface text, JetBrains Mono for code and values. No new fonts.
- **Motion must explain something:** where a value moved, what changed, what is still running. One main movement per screen; the rest stays quiet.
- **Timing:** use `--dur-1/2/3` and `--ease-out`. Entrances take at most 420 ms and nothing blocks a click. Animate only `transform`, `opacity` and SVG stroke.
- **Loops:** anything that moves for more than 5 seconds needs a pause control, or must stop by itself.
- **Reduced motion:** show the finished state at once (`motionOK()` from `js/motion.js`, or the CSS media query).
- **Rules:** no libraries, no build step, no `innerHTML`, contrast AA, works from 360px, visible focus, plain wording.

## Shared contract: `js/graphics.js` (agent 9)
`illustration(name)` returns an `aria-hidden` SVG element, about 200×120, that takes the page's colours. Names: `empty`, `waiting`, `error`, `offline`, `locked`, `done`. A stub exists already, so other agents can import it now.

## Wave 1: frontend
| # | Agent | Owns |
|---|-------|------|
| 1 | Landing | index.html, js/landing.js, css/landing.css |
| 2 | Dashboard | dashboard.html, js/dashboard.js, js/dashboard-model.js, css/dashboard.css, tests/dashboard.test.js |
| 3 | Result replay | result.html, js/result.js, js/result-model.js, css/result.css, tests/result.test.js |
| 4 | Array drawings | js/drawings.js, css/drawings.css, tests/drawings.test.js |
| 5 | Login | login.html, js/login.js, css/login.css |
| 6 | Workspace | workspace.html, js/workspace.js, css/workspace.css, tests/workspace.test.js |
| 7 | Settings | settings.html, js/settings.js, js/settings-model.js, css/settings.css, tests/settings.test.js |
| 8 | Shared design | css/app.css, js/ui.js, js/motion.js, tests/ui.test.js |
| 9 | Graphics set | js/graphics.js, css/graphics.css, 404.html, tests/graphics.test.js |
| 10 | Quality | js/replay.js, js/format.js, js/api.js, tests/replay.test.js, tests/api.test.js, new tests/pages.test.js, README.md |

## Wave 1 result
- **Built:** all 10 frontend jobs, by 10 agents in parallel.
- **Planner's integration check** in the browser at 1280px and 360px. Fixed:
  - The landing labels overlapped, and the light strip clashed with the dark panel.
  - The student's line is now on top in every drawing. Agents had chosen different orders.
  - Two animations shared the name `draw`, so one overrode the other.
  - The dashboard had an empty block under the score chart.
  - `serve.py` now serves `404.html`.
  - `countUp` was unused, so it is deleted.
- **Tests:** frontend 62 → 77.
- **Not checked:** Firefox and Safari, a screen reader, and reduced motion in a real browser.
