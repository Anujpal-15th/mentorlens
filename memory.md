# MentorLens Project Memory

Read this first to pick the project back up. Update it after every finished task.

Last updated: 23 Dec 2026

## What this is
MentorLens helps students whose LeetCode-style code fails. They paste the question, their `Solution` code and the failing test. It really runs the code, shows it step by step beside a verified correct version, stops at the first difference, and explains the mistake with hints before the answer.

The repo explainer and developer code review are for later. Users' own API keys are built (Settings page).

## Where to find things
| What | Where |
|---|---|
| Design (wins if documents disagree) | `docs/superpowers/specs/2026-11-04-mentorlens-design.md` |
| Task plan | `docs/superpowers/plans/2026-11-04-mentorlens-alpha.md` |
| JSON formats | `docs/api-contract.md` |
| Architecture | `docs/architecture.md` |
| Team rules | `docs/team-rules.md` |

## Team
| Person | Work | Tasks |
|---|---|---|
| Anuj (leader) | Backend, AI feedback, reviews and merges pull requests | 1, 5, 6, 7, 8, 9, 14 |
| Aryan | Python runner and sandbox | 2, 3, 4 |
| Abhi | Pages, visualization, consent checkbox | 10, 11, 12, frontend of 14 |
| Rudra | Samples, dashboard, docs | 13, 15 |

## Working rules
- All parts communicate through JSON over HTTP.
- Each task uses subagents to build and review, and goes in its own branch and pull request.
- After each task: update this file, explain the task to Anuj, and ask before starting the next.
- Claude merges its own pull requests into main once every check is green (Anuj's rule from 23 Dec). Only Anuj decides on teammates' and Dependabot's; Claude reviews those when told they are open.
- Never add a `Co-Authored-By` line to commits. 15 older commits on `main` still have one, and removing them is on hold.
- Dates are not decided, so do not assume deadlines.
- Never put API keys or passwords in the repo.

## Tech
Frontend: HTML, CSS, JavaScript, Monaco. Backend: Java 17 target, Spring Boot 4, Maven Wrapper, PostgreSQL (H2 in tests). Runner: Python, FastAPI, `sys.settrace`, Docker. AI: Gemini first, key in `AI_API_KEY`.

## Work done
| Work | Pull request | Result |
|---|---|---|
| New README and docs | 1, 2 | Merged |
| Task 1: design, plan, docs synced | 3 | Merged |
| Task 5: login, submissions, queue with 4 workers | 4 | Merged |
| Task 6: first difference between two runs | 5 | Merged |
| Task 7: Gemini client with validated JSON | 6 | Merged |
| Task 8: submission pipeline and score | 7 | Merged |
| Automatic checks: tests, CodeQL, Dependabot | 8 | Merged |
| GitHub Actions version updates | 9, 10, 11, 12 | Merged |
| Task 9: hints by level | 13 | Merged |
| Task 14 backend: consent and pilot groups | 14 | Merged |
| Final backend fixes from the whole-backend review | 15 | Merged |
| Dependabot updates (CodeQL v4, Maven 3.10.1) | 16, 17 | Merged |
| Aryan: Pylint script with JSON output | 18 | Merged |
| Aryan: FastAPI analysis service (`/health`, `/analyze`) | 19 | Merged into the wrong branch, so not on `main` |
| Aryan's service brought to `main` | 20 | Merged |
| Memory and Anuj's tasks | 21 | Merged |
| Frontend (Tasks 10-12): login, workspace, result replay, hints, sample mode | anuj-frontend | **Open, waiting for Anuj's merge** |

Also done:
- `main` has a `protect-main` ruleset: pull requests required, `backend-tests`, `runner-tests` and `frontend-tests` must pass, 0 approvals, no force pushes or deletion.
- Aryan has Write access. Abhi and Rudra aren't collaborators yet.
- 19 Nov: the team was told their tasks in the WhatsApp group "Circle".

## System test, 19 Nov
Run on latest `main` with a temporary PostgreSQL, the real backend and Aryan's service:
- Backend tests: 123 passed. Aryan's tests: 5 on `main`, 29 on pull request 20.
- Sign-up requires consent, login works, submitting without a token gives 401, and another student's submission gives 404.
- **A real submission ends `FAILED`, "code runner is unavailable"**, because the backend calls `POST /run` and only `/health` and `/analyze` exist.
- Pylint on the Two Sum sample found only style noise, not the real bug.

## Anuj's tasks
Backend tasks are done. Remaining, in order:
1. Merge pull request 20 once its checks pass.
2. Add Abhi and Rudra as collaborators with Write access.
3. Follow up daily with Aryan on the runner (`POST /run`), the top blocker.
4. Decide the team split: should Aryan's service also do analysis?
5. Get a Gemini API key and set `AI_API_KEY` to test real AI feedback.
6. Decide who pays for the AI and the server.
7. Agree alpha and pilot dates.
8. Get Dr. Shukla's approval of the new scope, update the synopsis, and re-export its PDF.
9. Learn the backend code well enough to explain it in the viva.
10. When the runner is ready: test the full flow end to end and fix mismatches.
11. If Aryan does analysis: make the backend call `/analyze`.

## Frontend, 26 Nov
Anuj chose to have Claude build the frontend (originally Abhi's). Run with `python frontend/serve.py`; the backend only allows CORS from port 5173. `result.html?sample=1` replays the real recorded Two Sum runs with example hint text, clearly labelled, for demos. 35 `node --test` tests. Tested live against the real backend on PostgreSQL: sign-up with consent, submit, then FAILED "runner unavailable" as expected. The project report is `D:/Download/pdf/MentorLens_Project_Report_v2`.

## Dashboard, motion and UX (23 Dec, branch `anuj-dashboard-ux`)
- **Backend:** `GET /api/submissions` returns the student's own rows, newest first, at most 50: `id, status, question` (140 characters), `createdAt, score, firstDifferenceLine, hintLevel`. It never returns code. 129 backend tests.
- **`index.html`:** the landing page. Its animated hero steps through Two Sum next to the correct version and stops at the first difference (step 8, line 9).
- **`dashboard.html`:** stat tiles that count up, a score trend chart, a status bar and recent submissions. It polls while any are queued or running. `?sample=1` shows example data with no login.
- **Motion:** `js/motion.js` (reveal on scroll) and CSS motion tokens. All of it is off under reduced motion. No animation library.
- **UX:**
  - The top bar has Dashboard first, and login now goes to the dashboard.
  - Toasts.
  - Show/hide password.
  - Workspace: draft autosave per email, "Load example", Ctrl+Enter, unsaved-changes warning and character counters.
  - Result page: a progress stepper (Queued, Running, Comparing, Writing feedback) and a "Back to dashboard" link.
- **Frontend tests:** 41.
- **Refine pass (23 Dec, branch `anuj-refine`):** tested live on PostgreSQL. Sign-up goes to the empty dashboard, and a submission fails as expected with "runner unavailable". Fixes:
  - The failed screen has "Try again", which resends the same code, and "Edit and resubmit".
  - The logo goes to the landing page when you're logged out.
  - On the landing page, the login links become dashboard links when you're signed in.
- **Built by:** 4 subagents in parallel, each on separate files.

## Company iteration, round 1 (23 Dec, branch `anuj-iteration`)
- **Process:** reviewers for UX, engineering and security, a planner's spec, 3 engineers in parallel, then a release review and a live check. The spec and results are in `docs/company/round-1.md`.
- **Backend:**
  - The list row has `passed`.
  - The student's real run survives a failed check of the AI's correct version.
  - Numbers compare with a tolerance of 1e-5.
  - A global daily AI cap of 300 (`AI_GLOBAL_DAILY_LIMIT`).
  - 100 submissions per student per day.
  - A login throttle per email: 10 failures in 15 minutes.
  - Indexes, and the correct version must keep one of the student's method names.
- **Frontend:**
  - "Solved" means passed.
  - The sample hides the correct code until hint 4.
  - A "caused it" red band.
  - A phone toggle for the two runs.
  - Logout clears local code; at most 50 submissions are kept.
  - The server URL works only on localhost.
  - The workspace starts empty, with Clear.
  - Login and sign-up never send an old token.
- **Tests:** backend 141, frontend 50.

## Company iteration, round 2 (23 Dec, branch `anuj-iteration-2`)
- **Accessibility:**
  - Focus is kept on the result page.
  - Replay keys work only while the replay is focused.
  - The verdict is announced.
  - Contrast fixes.
  - A skip link.
  - The editor explains how to Tab out of it.
  - A Pause button on the hero.
  - Field errors are linked to their fields.
  - Login uses a button group.
- **Operations:**
  - A sweep re-queues stuck rows every 60 s.
  - `backend/.env` is loaded.
  - `GET /api/health`.
  - The submission id on log lines.
  - `python frontend/serve.py`, a no-cache dev server.
- **Not done, on purpose:** score columns, self-hosting Monaco, a start script. The reasons are in `docs/company/round-2.md`.
- **Tests:** backend 143, frontend 53.

## Settings: your own AI key (23 Dec, branch `anuj-ai-settings`)
- **Page:** `settings.html` lets a student save their own key for Google Gemini, OpenAI, Anthropic Claude or OpenRouter, and Test or Remove it. There is no model setting: the server picks the model from the provider's own list when the key is saved (Anuj asked for this on 23 Dec).
- **Storage:** the key is encrypted with AES-256-GCM (`AI_KEY_SECRET`, or derived from `JWT_SECRET`). It is never returned or logged; only the last 4 characters are shown.
- **Endpoints:** `GET /api/me`, `PUT` and `DELETE /api/me/ai-key`, and `POST /api/me/ai-key/test` (5 a minute).
- **Pipeline:** uses the student's own key when one is saved, which skips the global cap of 300. The per-student limit of 20 still applies. Otherwise it uses the server's Gemini key.
- **Code:** `GeminiAiClient` is now `LlmAiClient`, with one prompt and validation path. `AiProviders` holds the per-provider HTTP calls, with fixed base URLs.
- **Consent text:** now says "Google Gemini, or one I choose in Settings".
- **Tests:** backend 165, frontend 57.

## Company iteration, round 3 (23 Dec, branch `anuj-iteration-3`)
- **Own AI key:**
  - An unreadable key never falls back to the server key.
  - The result has `ownKeyProblem` (`UNREADABLE`, `REJECTED`, `NO_CREDIT`, `UNAVAILABLE`), shown in plain words with a link to Settings.
  - Refused keys don't use up the 20 daily AI uses.
  - Each key is encrypted for its owner only, and `AI_KEY_SECRET` needs at least 32 characters. Keys saved before round 3 must be saved again.
  - Test key: 30 a minute across all students, 5 a minute each.
- **Queue:** one submission per student at a time.
- **First difference:** uses the same number tolerance as the output check.
- **Frontend:** copied helpers merged into `ui.js`, `motion.js` and `format.js`; one name for the sample link.
- **Tests:** backend 188, frontend 62.

## Company iteration, round 4 (23 Dec, branch `anuj-iteration-4`)
- **Process:** Anuj wants 10 frontend and 10 backend agents in each run, focused on graphics and motion. Each agent owns its own files, and the brief is in `docs/company/round-4.md`.
- **Design idea:** two lines run together and part at the first difference. The student's line is red and on top, the correct one is green, and a ring marks the split. `js/graphics.js` draws the empty, waiting, error, offline, locked and done states with it.
- **Wave 1, frontend (done):** landing hero, dashboard activity calendar, split timeline and old → new values in the replay, sliding array pointers, two-part login, workspace tick marks with a fixed submit bar, provider cards in Settings, page transitions, a 404 page, and `tests/pages.test.js`, which checks every page.
- **Wave 2, backend (done, branch `anuj-iteration-4-backend`):**
  - `GET /api/submissions/{id}` returns the real `stage`, and the progress steps use it.
  - The first-difference finder copes with extra or missing lines and recursion.
  - The server finishes or re-queues work when it shuts down.
  - Cut-off AI replies are rejected, and the prompt asks for simpler hints.
  - The runner client names the wrong field in its log. The reply limits are in `docs/api-contract.md`, for Aryan.
- **Design:** Anuj found the look poor on 23 Dec and chose "clean and professional" (like Stripe, Notion or Apple). He rejected an exam-paper, a railway and a signals theme. The whole site is rebuilt in that style on branch `anuj-clean-design`. The rules are in `docs/company/redesign.md`.
- **Tests:** backend 219, frontend 79.

## Code runner (23 Dec, branch `anuj-code-runner`)
- **Why Claude built it:** it was Aryan's task (Tasks 2-4), but every submission failed without it, and Anuj asked for it on 23 Dec. Aryan needs to know, and can review it and take it over.
- **Files:** `runner/harness.py` (reads the test, runs the code, records steps), `runner/sandbox.py` (one new process or container per run), `POST /run` in `runner/app.py`, `runner/Dockerfile`, `runner/test_run.py`.
- **Modes:** Docker is the default. `RUNNER_MODE=local` runs without Docker, only for your own code on your own computer, because it is not a real sandbox. Without either, `/run` answers 503.
- **Checked:** it reproduces the recorded Two Sum traces exactly. Five real submissions went through the whole app: a wrong and a fixed Two Sum, a linked list, a crash and an endless loop.
- **Not yet:** design questions with several calls, and `input()`.
- **Input it accepts:** also plain functions, `:type` comments instead of hints, curly quotes and a pasted `Output:` line.
- **Tests:** runner 78, plus one Docker test.

## AI fills in the question and test (23 Dec, branch `anuj-ai-fill-test`)
- Students can paste only their code. `POST /api/tests` has the AI work out the question, suggest 6 inputs and write a solution. The server runs that solution for the expected outputs and returns the first test the student's code really fails.
- The solution is never returned. Anything the student typed is kept. Limits: 3 a minute and 20 a day per student, 100 a day on the server's key.
- Prompt: `prompts/tests.txt`. Not tried with a real AI key yet.

## Round 5: review, security audit and nav bar (23 Dec, branch `anuj-nav-and-audit`)
- Nine review findings and seven security findings fixed; the list is in `docs/company/round-5.md`.
- `TRUNCATED` now means the code finished but not every step was kept, so it can pass. An endless loop is `TIMED_OUT`.
- `GET /api/submissions/{id}` also returns `submitted` (code, question, test). `firstDifference` has `correctStep`.
- The server listens on this computer only, unless `SERVER_ADDRESS` is set.
- Student code can still fake its own result with effort; Docker protects the computer, not the grade.

## Open review points for Aryan
- Disable Pylint rules `C0103`, `C0114`, `C0115`, `C0116` and `R0903`, which flag names LeetCode forces on students.
- Errors use `{"detail": ...}`; the contract uses `{"error": ...}`.
- No limit on Pylint runs at the same moment.

## Not built
- Samples (Task 13): only `two_sum_sorted_wrong_pointer` exists.
- Dashboard (Task 15): built on 23 Dec as `GET /api/submissions` plus `dashboard.html`. There is no separate `/progress` endpoint, because the page works out its stats from the list.

## Open decisions
1. **Team split, waiting for Anuj.** Proposal: Anuj keeps the backend, JSON passing and the AI call. Aryan's Python service takes the runner and analysis (`/analyze`: Pylint findings, measured complexity, first difference, score). This would move Java code to Python and change the design, plan and contract. Fallback: move only Pylint and measured complexity.
2. Who pays for AI and the server, and the budget.
3. Alpha and pilot dates.
4. Dr. Shukla's approval of the new scope. The synopsis still describes the old design, and its PDF has only the cover page.

## Known limits
- Never run with a real AI key. Runs end to end with the real runner.
- Team chat is the WhatsApp group "Circle". Claude drafts messages, and Anuj approves each before it's sent.
- Failed AI calls count toward the daily limit of 20, which can overshoot by 3.
- Numbers within 1e-5 count as equal, so `1` equals `1.0`. Questions with several valid answers can be wrongly marked as failing.
- The Docker sandbox is tested only in the automatic checks on GitHub; Docker isn't installed on Anuj's laptop.
- Assign pilot groups before students start, because unassigned students see the comparison.

## Check in Aryan's pull requests
- Student code can't easily fake the reply, including by printing JSON or through `random._os`.
- `/run` isn't reachable from the internet.
- Variables exclude `self` and memory addresses, and every step's `line` is an integer.
- `output` holds the changed input for in-place questions.
- `runner/requirements.txt` is added with the first test.
