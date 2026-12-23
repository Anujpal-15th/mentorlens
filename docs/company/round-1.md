# Round 1: review, plan, spec

Here is how the team worked this round:

- **Discovery:** three reviewers worked in parallel, read-only. One covered product and UX, one covered engineering, and one covered QA and security.
- **Planning:** the planner merged 28 findings into the work below. Each engineer owns separate files.
- **Out of scope:** the code runner (`POST /run`), which belongs to Aryan.

## Keep (rated good by the reviewers)
- The database-backed queue: an atomic claim, a requeue at startup, and the student lock that enforces `MAX_ACTIVE`.
- Error handling: one `{error}` shape, no leaked internals, and every lookup scoped to the student.
- The frontend renders only through `textContent`, and its models don't touch the DOM, so they can be tested.
- The landing hero, the replay with its step-8 marker, the hint ladder, and the honest notices.
- One consistent look across pages, with reduced-motion support.

## Contract change
- `GET /api/submissions`: each row gains `"passed": true | false | null`. The value is `null` unless the status is DONE.

## Backend engineer (backend/** only)
| # | Item | Source |
|---|------|--------|
| B1 | Add `passed` to the list row (from `result.passed`), and document it in `docs/api-contract.md`. | Engineering 1, UX 2 |
| B2 | If the run that checks the AI's correct version fails, the student's real result must survive. Finish DONE without the AI explanation instead of FAILED. | Engineering 2 |
| B3 | Compare outputs with numeric tolerance: two numbers are equal when `abs(a - b) <= 1e-5`. This applies inside arrays too. Booleans never equal numbers. | Engineering 3 |
| B4 | Add a global daily AI cap (`app.ai.global-daily-limit`, default 300) and a per-student cap of 100 submissions a day (429 with a clear message). | Security 1, 4 |
| B5 | Add a failed-login throttle per email: 10 failures in 15 minutes gives 429. | Security 3 |
| B6 | Add indexes: `(user_id, created_at)` and `(status, created_at)`. | Engineering 10 |
| B7 | The prompt forbids hardcoding the expected output. Reject a correct version that lacks the student's method name. | Security 7 |

## Frontend engineer A (result page, shared JS)
Owns: `result.*`, `replay.js`, `result-model.js`, `api.js`, `ui.js`, `app.css`, and tests for these.
| # | Item | Source |
|---|------|--------|
| A1 | The sample result hides the correct code until hint level 4. | UX 1 |
| A2 | First difference: the "caused it" line gets a full red band with a label. Remove the raw "line" event chip. | UX 3 |
| A3 | When `firstDifference` is null, use neutral wording. | Engineering 6 |
| A4 | Polling retries on status 0 and on 5xx. Move `res.text()` inside the try. | Engineering 7 |
| A5 | Logout clears every `mentorlens.*` key except `apiBase`. Use a shared `storeSubmission()` that keeps only the newest 50. | Security 6, Engineering 8 |
| A6 | Honour `apiBase` only on localhost or 127.0.0.1. | Security 2 |
| A7 | Below 640px, add a "Your run / Correct run" toggle and a "Go to hints" link. | UX 6 |
| A8 | Fix the top bar at 360px so "Log out" isn't clipped. | UX 7 |
| A9 | Accessibility: What/Where/Why become buttons with `aria-pressed`. Announce only the new hint. Switch the step counter's live region off during playback. | UX 9 |
| A10 | "Edit and resubmit" writes this submission into the draft first. | UX 10 |
| A11 | Add `tests/ui.test.js`: `safeNext` rejects off-site and odd destinations. | QA 1 |

## Frontend engineer B (dashboard, workspace, login)
Owns: `dashboard.*`, `dashboard-model.js`, `workspace.*`, `login.*`, `index.html`, `landing.*`, and tests for these.
| # | Item | Source |
|---|------|--------|
| C1 | "Solved" counts `passed === true`. Sample data gets `passed`, and the test is fixed. | Engineering 1, UX 2 |
| C2 | Sample dashboard: "Open" appears only on the Two Sum row. A signed-in visitor gets a banner linking to their own dashboard. | UX 4 |
| C3 | The workspace starts empty with placeholders. Keep "Load example" and add "Clear". | UX 5 |
| C4 | Login explains why when `?next=` is present. "Server settings" shows only on localhost. | UX 8, Security 2 |

## Deferred to a later round
- A sweep for stuck QUEUED or RUNNING rows.
- Storing score and passed as columns.
- Self-hosting Monaco and adding a CSP.
- Revoking tokens.
- Giving back AI quota after an outage.

## Result
- **Built:** all 22 items (B1–B7, A1–A11, C1–C4).
- **Release review:** asked for 5 changes, all fixed:
  - Logging out from the workspace wrote the draft back into the browser.
  - The 429 messages were wrong for the daily submission cap and for the login throttle.
  - The "no difference" text appeared even when no comparison ran.
  - The method-name check counted names inside comments.
- **Live check found a 6th bug, fixed:** a stale token in the browser made the server reject the next login, so a student whose session expired could not log back in. Login and sign-up now never send the token.
- **Tests:** backend 129 → 141, frontend 41 → 50.
