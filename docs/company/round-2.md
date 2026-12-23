# Round 2: review, plan, spec

- **Discovery:** two reviewers, read-only. One covered accessibility and demo polish (WCAG 2.2 AA), the other platform and operations, including the items deferred in round 1.
- **Out of scope:** the code runner (`POST /run`), which belongs to Aryan.

## Kept from round 1
- The text contrast in the light shell passes.
- Reduced motion is handled everywhere.
- The landmarks and heading order are sound.
- The textContent-only rendering.
- The database-backed queue.

## Not doing, with reasons
- **Score and passed as columns:** the list is capped at 50 rows and polled only while something is pending. With `ddl-auto=update`, old rows would need a backfill. Revisit if the list measures over 300 ms.
- **Self-hosting Monaco, SRI or a CSP:**
  - SRI covers only `loader.js`.
  - Self-hosting means committing several MB or adding a build step.
  - A CSP is likely to break the editor.
  - The version is pinned and rendering is text-only. Revisit before any public hosting.
- **One-command start script:** after O2 and O3 it is two documented commands.

## Backend and ops engineer
Owns: backend/**, docs/api-contract.md, README.md, backend/README.md.
| # | Item |
|---|------|
| O1 | Sweep for stuck rows. The queue tracks the ids it holds (`inHand`). Every 60 s (`app.queue.sweep-ms`), and at startup, rows that are QUEUED or RUNNING but not in hand are put back in the queue. `requeue(id)` only changes RUNNING to QUEUED. Turn on scheduling. Tests set the sweep interval to 1 h. |
| O3 | Load `backend/.env` (`spring.config.import=optional:file:.env[.properties]`). Update the backend README: a `.env` example with placeholders only, the full variable table, the SQL to create the database, and the Windows commands. Fix the stale status paragraphs in the root README. Warn at startup when `AI_API_KEY` is blank. |
| O4 | `GET /api/health` needs no login. It runs `select 1` and returns `{"status":"UP"}`. Document it in the API contract. |
| O5 | Put the submission id on every log line through MDC in `SubmissionQueue.run`. Set `logging.pattern.level`. |

## Frontend engineer A (result page, shared CSS)
Owns: result.html, js/result.js, js/replay.js, js/result-model.js, js/ui.js, css/app.css, and tests for these.
| # | Item |
|---|------|
| X1 | Focus never falls back to the top of the page. Hint button: keep one button, change its label, use `aria-disabled`. Before "more" is hidden, focus the last explanation item. A disabled step button hands focus to the scrubber. |
| X2 | Replay shortcuts work only while focus is inside `#replay` (`tabindex="0"`). The hint text says "when the replay is focused". |
| X6 | When a real analysis finishes after waiting, focus the verdict heading (`tabindex="-1"`) and set `document.title`. |
| X8 | Contrast: `--code-muted` becomes `#8b98b4`, `--tok-com` becomes `#7f9494`, input borders `#858d9c`. Index labels and the highlighted-row line number reach at least 4.5:1. `.input:focus` uses a transparent 2px outline, not none. |
| X9 | A "Skip to content" link as the first focusable element, added by `renderTopBar`, linking to `main`. Make sure `main` has an id. |

## Frontend engineer B (workspace, login, landing, dev server)
Owns: workspace.html, js/workspace.js, login.html, js/login.js, index.html, js/landing.js, css/landing.css, css/dashboard.css, frontend/README.md, new frontend/serve.py, and tests.
| # | Item |
|---|------|
| X3 | A visible hint under the editor: "Press Ctrl+M (Ctrl+Shift+M on Mac) to let Tab move focus out of the editor." In the fallback textarea, Esc then Tab leaves. Monaco line numbers use `#8b98b4`. |
| X4 | A Pause/Play button for the landing hero animation, visible at every width. |
| X5 | Workspace validation: each missing field gets `aria-invalid` and focus moves to the first one; this clears on input. Help text and messages are linked with `aria-describedby`. |
| X7 | The Log in / Sign up switch becomes `role="group"` with `aria-pressed` buttons, not tabs. |
| O2 | `frontend/serve.py`: a dev server on 127.0.0.1:5173 that sends `Cache-Control: no-cache` and serves `.js` as `text/javascript`. The README uses `python frontend/serve.py`. |

## Result
- **Built:** all items, O1–O5 and X1–X9.
- **Release review:** approved, with one wording nit, now fixed (the sample error message named the old server command).
- **Live check:** passed.
  - `GET /api/health` returns `{"status":"UP"}`.
  - The dev server sends `Cache-Control: no-cache` and `text/javascript`.
  - The skip link and the hero Pause button are present.
  - Replay keys work only while the replay is focused.
- **Tests:** backend 141 → 143, frontend 50 → 53.
