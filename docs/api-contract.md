# API Contract

This is the agreed data format. Do not change it without telling the whole team.

## Frontend to Backend

### Health check

`GET /api/health`

No login needed. Returns HTTP 200 with `{ "status": "UP" }` when the server can reach its database, and HTTP 500 with `{ "error": "message" }` when it cannot.

### Sign up and log in

`POST /api/auth/register` and `POST /api/auth/login`

Request (login): `{ "email": "a@b.com", "password": "..." }`

Request (register): `{ "email": "a@b.com", "password": "...", "consent": true }`. `consent` must be `true` (the student agreed to the pilot terms). If it is missing or `false`, the response is HTTP 400 with `{ "error": "message" }` and no account is created.

When the server sets `ALLOWED_EMAIL_DOMAIN`, register also returns HTTP 400 with `{ "error": "message" }` for an email at any other domain.

Response (both): `{ "token": "..." }`. Send it on later calls as `Authorization: Bearer <token>`.

### Submit code

Submitting and checking for the result are two calls, because submissions wait in a queue.

`POST /api/submissions`

Request:
```json
{
  "language": "python",
  "question": "Given a sorted array, return the 1-based positions of the two numbers that add up to target.",
  "code": "class Solution: ...",
  "failingTest": {
    "inputText": "numbers = [2,7,11,15], target = 9",
    "expectedText": "[1,2]"
  }
}
```

`inputText` and `expectedText` are pasted as the coding platform shows them. The backend parses them.

Response: HTTP 202
```json
{ "id": "abc123", "status": "QUEUED" }
```

### List your submissions

`GET /api/submissions`

The signed-in student's own submissions, newest first, at most 50. No body. A student with none gets `[]`.

```json
[
  {
    "id": "abc123",
    "status": "DONE",
    "question": "Given a sorted array, return the 1-based positions of the two numbers that add up to target.",
    "createdAt": "2026-12-23T10:15:30.123456Z",
    "passed": false,
    "score": 72,
    "firstDifferenceLine": 9,
    "hintLevel": 1
  }
]
```

- `question` is the start of the question on one line, at most 140 characters.
- `passed` is `true` or `false` when `status` is `DONE`, otherwise `null`.
- `score` and `firstDifferenceLine` come from the result. Each is `null` unless `status` is `DONE` and the result has it.
- `hintLevel` is the last hint level shown, or `0` when there is none.
- Code, the correct version and error messages are never included.

### Check a submission

`GET /api/submissions/{id}`

```json
{
  "status": "DONE",
  "queuePosition": 0,
  "stage": null,
  "error": null,
  "submitted": { "code": "class Solution: ...", "question": "Two Sum ...", "inputText": "numbers = [2,7,11,15], target = 9", "expectedText": "[1,2]" },
  "result": {
    "outcome": "NORMAL",
    "error": null,
    "passed": false,
    "actualOutput": [],
    "expectedOutput": [1, 2],
    "studentTrace": [],
    "correctTrace": [],
    "firstDifference": { "step": 8, "line": 9, "variable": "left", "yours": 1, "correct": 0, "correctStep": 8 },
    "explanation": {
      "what": "Your code returned [] and the expected answer was [1, 2].",
      "where": "On line 9, left moved when the total was too big.",
      "why": "In a sorted array, moving right is what makes the total smaller."
    },
    "mistakeType": "wrong-pointer-moved",
    "complexity": { "time": "O(n)", "space": "O(1)" },
    "score": 72,
    "hint": { "level": 1, "text": "When the total is too big, which pointer makes it smaller?" },
    "ownKeyProblem": null
  }
}
```

Field rules:
- `language` is `python` for now.
- `status` is one of `QUEUED`, `RUNNING`, `DONE`, `FAILED`. `result` is `null` until `DONE`. `queuePosition` is `0` once it is no longer waiting.
- `stage` says what a `RUNNING` submission is doing: `RUNNING_CODE`, `WRITING_FEEDBACK` or `COMPARING`. It is `null` for every other status.
- `error` is `null` unless `status` is `FAILED`, when it is a message string.
- `outcome` is one of `NORMAL`, `EXCEPTION`, `TIMED_OUT`, `TRUNCATED`, `UNSUPPORTED`. `UNSUPPORTED` means the question type is not supported yet.
- `score` is a code quality score, a whole number from 0 to 100. It is `null` when no checked AI reply is available, or when the AI reported issues and none could be used. It is a guide, not a grade.
- `line` is the line number in the submitted code. `correctStep` is the step of the correct run that shows the correct value; it differs from `step` when the two versions have different lines.
- `submitted` is what the student sent, always present.
- `TRUNCATED` means the code ran to its end and gave its answer, but took more steps than can be recorded. It can pass.
- `correctTrace` is `null` when no tested correct version is available. `firstDifference` is `null` in that case, and also when the runs can't be aligned or no difference was found.
- Pilot: for students in the explanation-only group, `correctTrace` and `firstDifference` are always `null`, even when a tested correct version exists. Everything else (the student's own trace, `explanation`, `score`, hints, and the level 4 correct code) is unchanged. The page must treat these two as "not shown" and must not infer from them that no checked explanation is available. The group is set by admins and is not exposed by any API.
- `passed` is `true` when the run ended normally and the output equals the expected output. Numbers may differ by up to 0.00001, also inside lists and objects. Booleans never equal numbers, and strings must match exactly.
- `result.error` is the error message from the real run of the student's code, such as a crash message, or `null` if there was none. It is separate from the top-level `error`.
- `explanation` is `null` when the AI is unavailable or its reply is not usable.
- `noCheckedExplanation` is an extra boolean, present and `true` only when the AI replied but its correct version failed the test, could not be run, or did not keep the student's method name. All AI fields are then `null`, and the page should say no checked explanation is available. It is left out otherwise.
- The correct version is never included in this response.
- `ownKeyProblem` says why the student's own AI key gave no feedback. It is `null` otherwise, and only ever set when the student has a saved key and the AI was needed. All AI fields are then `null`, and the server's key is never used instead. Pilot groups see it alike.
  - `UNREADABLE`: the saved key can no longer be decrypted, so no call was made. The student must save it again.
  - `REJECTED`: the provider answered 401 or 403.
  - `NO_CREDIT`: the provider answered 402 or 429.
  - `UNAVAILABLE`: a 5xx, a timeout or any other failed call.

### Get the next hint

`GET /api/submissions/{id}/hints/next`

```json
{ "level": 2, "text": "Look at line 9 with the test above.", "correctCode": null }
```

Levels: 1 nudge, 2 pointer, 3 guided fix, 4 correct version. `correctCode` is only filled in at level 4.

The result already shows level 1, so the first call returns level 2. Each call moves one level on. Once at level 4, further calls repeat level 4.

Returns HTTP 404 with `{ "error": "message" }` when the submission does not exist, belongs to another student, is not `DONE`, or has no checked AI reply.

### Your settings and your own AI key

All four need a login. A student with a saved key has their AI feedback made with that provider, model and key; the global daily limit does not apply to them, and the limit of 20 a day per student still does (a `REJECTED` or `NO_CREDIT` call does not count toward it). Without a saved key the server's key is used. The key is stored encrypted and is never returned.

`GET /api/me`

```json
{ "email": "a@b.com", "ai": { "provider": "ANTHROPIC", "model": "claude-opus-5-6", "hint": "a1b2", "readable": true } }
```

`ai` is `null` when no key is saved. `hint` is the last 4 characters of the key. `readable` is `false` when the saved key can no longer be decrypted.

`PUT /api/me/ai-key`

```json
{ "provider": "ANTHROPIC", "apiKey": "..." }
```

Response: HTTP 200 with the `ai` object.

```json
{ "provider": "ANTHROPIC", "model": "claude-opus-5-6", "hint": "a1b2", "readable": true }
```

- `provider` is one of `GEMINI`, `OPENAI`, `ANTHROPIC`, `OPENROUTER`.
- `apiKey` is 10 to 300 printable ASCII characters with no whitespace.
- The server asks the provider which models the key may use, picks one and returns it as `model`. A key that the provider refuses gives `400` and is not saved. When the provider cannot be reached, the key is saved with `"model": null` and the model is picked on first use.
- At most 5 saves a minute per student and 30 a minute across all students, then HTTP 429.
- Anything else is HTTP 400 with `{ "error": "message" }`.

`DELETE /api/me/ai-key`

Removes the saved key. Response: HTTP 204 with no body, also when none was saved.

`POST /api/me/ai-key/test`

No body. Makes one small call with the saved key. Response: HTTP 200 with

```json
{ "ok": true }
```

or

```json
{ "ok": false, "message": "HTTP 401: the key was rejected" }
```

HTTP 400 with `{ "error": "message" }` when no key is saved. At most 5 calls a minute per student and 30 a minute across all students, then HTTP 429 with `{ "error": "message" }`.

### Find a failing test

`POST /api/tests` (login needed)

```json
{ "code": "class Solution: ...", "question": "", "inputText": "" }
```

`question` and `inputText` are optional: what the student already wrote. The AI works out the question, suggests up to 6 inputs and writes a solution. The server runs that solution to get each expected output, runs the student's code, and returns the first test it fails.

```json
{ "question": "Given a sorted array ...", "inputText": "numbers = [2,7,11,15], target = 9", "expectedText": "[1,2]", "fails": true }
```

- `fails` is `false` when the student's code gave the right answer on every input tried.
- The solution is never returned.
- Uses the student's own key when one is saved, otherwise the server's key.
- At most 3 a minute and 20 a day per student, and 100 a day on the server's key, then HTTP 429.
- HTTP 503 with `{ "error": "message" }` when no key is set up, the provider or runner fails, or the reply cannot be used. HTTP 422 when the code or the tests cannot be run.

### Errors

| Case | Response |
| --- | --- |
| Invalid input, such as empty code, an unknown language, a NUL character in a text field, or a malformed body | HTTP 400 with `{ "error": "message" }` |
| No token, or an invalid one | HTTP 401 with `{ "error": "message" }` |
| Valid token for a user that does not exist | `POST /api/submissions` and `/api/me`: HTTP 401 with `{ "error": "message" }`. `GET` on a submission or its hints: HTTP 404 with `{ "error": "message" }` |
| Wrong email or password at login | HTTP 401 with `{ "error": "message" }` |
| Unknown path | HTTP 404 with `{ "error": "message" }`. Outside `/api/auth/**`, a request without a valid token gets 401 first |
| Submission id does not exist or belongs to another student | HTTP 404 with `{ "error": "message" }` |
| Wrong HTTP method | HTTP 405 with `{ "error": "message" }` |
| Request body over 256 KB | HTTP 413 with `{ "error": "message" }` |
| `Content-Type` is not JSON | HTTP 415 with `{ "error": "message" }` |
| A student already has 3 submissions `QUEUED` or `RUNNING`, or has made 100 submissions since 00:00 UTC, or too many requests to `/api/auth/**` from one address, or 10 failed logins for one email within 15 minutes (the right password is then refused too), or more than 5 key tests in a minute by one student or 30 by all students | HTTP 429 with `{ "error": "message" }` |
| The limit on `/api/auth/**` requests from one address, among the 429 cases above | Also sends `Retry-After: 60` (seconds). The other 429 cases send no `Retry-After` |
| Unexpected server error | HTTP 500 with `{ "error": "message" }` |
| The runner failed while processing | The check call returns `status` `FAILED` with `error` set. Not an HTTP error. |
| Only the AI failed | The real result and trace, with `explanation` set to `null` |

The student's code crashing or timing out is **not** an API error. It returns normally with `outcome` set to `EXCEPTION` or `TIMED_OUT`.

A submission that fails inside the backend ends with `status` `FAILED` and a message.

If only the AI fails, return the real test result and trace, with `explanation` set to `null`.

## Backend to Runner

`POST /run`

Request:
```json
{
  "language": "python",
  "code": "class Solution: ...",
  "inputText": "numbers = [2,7,11,15], target = 9"
}
```

The runner reads the method name and parameter names from the code, and converts `inputText` into arguments.

Response:
```json
{
  "outcome": "NORMAL",
  "output": [],
  "stdout": "",
  "error": null,
  "steps": [
    {
      "step": 1,
      "line": 2,
      "event": "call",
      "function": "twoSum",
      "variables": { "numbers": [2, 7, 11, 15], "target": 9 }
    }
  ]
}
```

`outcome` is one of `NORMAL`, `EXCEPTION`, `TIMED_OUT`, `TRUNCATED`, `UNSUPPORTED`.

`event` is one of `call`, `line`, `return`.

Every step's `line` must be sent as an integer. A reply with a missing, null or non-numeric `line` cannot be parsed, and the submission ends as `FAILED`.

Every step needs `step`, `line`, `event`, `function` and `variables`. `output` must be present when `outcome` is `NORMAL` (`null` is allowed). Extra fields are ignored.

The whole reply is at most 5 MB and must arrive within 30 seconds, so the runner needs its own shorter time limit. When there are too many steps it stops recording, lets the code finish, and reports `TRUNCATED` with the real `output`. A run that then never ends is `TIMED_OUT`.

The reply must be valid JSON. Python's `json.dumps` writes `Infinity` and `NaN`, which are not JSON, so send those values as the strings `"inf"`, `"-inf"` and `"nan"`.

`variables` must not include `self` or memory addresses (such as `<Foo object at 0x7f...>`). They differ between runs and would show up as false differences.
