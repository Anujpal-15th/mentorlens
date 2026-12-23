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

## Wave 2: backend brief (every backend agent)
- Refine, do not rewrite. "No change needed" is a good answer when the code is right.
- Look for real defects first, then clarity, then missing tests. Every behaviour change needs a test.
- No new dependencies. Do not change a public signature or an API field that another agent uses.
- Your copy of the project is private. Run Maven only through `bash <scratchpad>/check.sh`, which allows one build at a time because the machine has little free memory.

**Contract change:** `GET /api/submissions/{id}` gains `"stage"`: `"RUNNING_CODE"`, `"WRITING_FEEDBACK"` or `"COMPARING"` while the status is RUNNING, otherwise `null`. The `stage` field already exists on `Submission`.

| # | Agent | Owns (with their tests) |
|---|-------|------|
| 1 | Pipeline | SubmissionPipeline, Score, PipelineException, Submission |
| 2 | Queue | SubmissionQueue, BackendApplication |
| 3 | History | SubmissionController, HintController, SubmissionRepository |
| 4 | AI feedback | LlmAiClient, AiFeedback, AiFeedbackParser, AiClient, AiCallException, prompts/feedback.txt |
| 5 | Providers | AiProviders, AiProvider, AiKey, KeyCrypto |
| 6 | Login | AuthController, User, UserRepository, PilotGroup |
| 7 | Settings API | MeController, FixedWindow |
| 8 | Comparison | RunComparer, Step, FirstDifference |
| 9 | Runner client | HttpRunnerClient, RunResult, RunnerClient |
| 10 | Platform | ApiExceptionHandler, HealthController, NoNul, SecurityConfig, BodyLimitFilter, AuthRateLimitFilter, application.properties, docs/api-contract.md, backend/README.md |

## Wave 2 result
- **Built:** all 10 backend jobs, by 10 agents in private copies. All ten changes merged without conflicts.
- **Planner's integration:** a re-queued row clears its stage; Settings can change the model without typing the key again; the runner's new limits are in the contract; the result page's progress steps follow the real `stage`.
- **Biggest fix:** the comparison no longer reports a false first difference when the correct version has extra or fewer lines.
- **Tests:** backend 188 → 219, frontend 77 → 79.
- **Not checked:** the new AI prompt against a real provider, and the runner client against a real runner.
- **Known limit:** when the two versions have different line numbers, the replay still lines the runs up by step number, so the correct pane can show a different moment.
