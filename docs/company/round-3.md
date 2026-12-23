# Round 3: review, plan, spec

- **Discovery:** two read-only reviewers. One covered the security of the new "own AI key" feature, the other covered simplicity, tests and consistency.
- **Out of scope:** the code runner (`POST /run`), which belongs to Aryan.

## Keep as the pattern
- DOM-free model files tested with a fake fetch.
- `AiProviders`: one method per provider, fixed URLs, one shared prompt and parser.
- The database as the queue, with atomic state changes.

## Contract changes
- `GET /api/me`: `ai` gains `"readable": true | false`. It is false when the saved key can no longer be decrypted.
- The submission result gains `"ownKeyProblem"`: `null`, `"UNREADABLE"`, `"REJECTED"` (401 or 403), `"NO_CREDIT"` (402 or 429) or `"UNAVAILABLE"` (5xx, timeout, or any other failed call). It is only set when the student has a saved key.

## Backend engineer
Owns: backend/**, docs/api-contract.md, README.md.
| # | Item |
|---|------|
| S1 | An unreadable saved key never falls back to the server key. Skip the AI and set `ownKeyProblem: "UNREADABLE"`. `/api/me` reports `readable: false`. |
| S2 | A failing own key is reported through `ownKeyProblem`. REJECTED and NO_CREDIT do not use up one of the 20 daily AI uses. There is still no fallback to the server key. |
| S3 | A limit of 30 key tests a minute across all students, on top of the 5 a minute per student. |
| S4 | One student cannot fill the worker pool: run at most one submission per student at a time, without blocking a worker while waiting. |
| S5 | `AI_KEY_SECRET` must be at least 32 characters when set; otherwise startup fails. |
| S6 | Bind each encrypted key to its owner: the user id goes in as GCM additional data. |
| S7 | `RunComparer` uses the same numeric tolerance as the output check. Move `sameValue` into `compare/` and use it in both places. |
| S8 | One `FixedWindow` limiter replaces the two copies (`AuthRateLimitFilter`, `MeController`). |
| S9 | Tests: undecryptable key, provider exception and blank reply on Test key, and a short JWT secret. |
| S10 | Docs: README lines about Gemini and user keys, the backend README line about a missing `AI_API_KEY`, and the unbuilt "Get progress" endpoint removed from the contract. |

## Frontend engineer
Owns: frontend/**.
| # | Item |
|---|------|
| F1 | The result page explains `ownKeyProblem` in plain words with a link to Settings. The Settings page shows "This key can no longer be read. Save it again." when `readable` is false. |
| F2 | One name for the sample link: "See the sample result" (the nav stays "Sample"). Use "log in", not "sign in". |
| F3 | Shared helpers instead of copies: `spinner()`, `draftKey()`, `bindReveal()`, guarded storage, `countUp()`, `motionOK()`, `scoreTone()` and `highlight()`. |
| F4 | Hint and result model tests: hint level out of range, a stored correct version surviving a failed call, score clamping, and the mistake-type label. |
| F5 | Frontend README: the Gemini wording and the missing files in "Code layout". |

## Not doing
- **Removing `firstDifferenceLine` from the list row:** no page reads it, but it is in the contract, and the contract says to tell the team before changing it.

## Result
- **Built:** all items, S1–S10 and F1–F5.
- **Release review:** the planner read the queue, the pipeline and the key code. One fix: Gemini answers a wrong key with HTTP 400 (`API_KEY_INVALID`), which now counts as `REJECTED`.
- **Live check:** Settings reports an unreadable key, and the result page shows the rejected-key message with a link to Settings. Both used simulated data; no real provider was called.
- **Tests:** backend 165 → 188, frontend 57 → 62.
