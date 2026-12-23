# Runner Service (Python)

Owner: Aryan

## Running code: `POST /run`
Runs a student's `Solution` class on one test and returns every step. The format is in `docs/api-contract.md`.

| File | What it does |
| --- | --- |
| `harness.py` | Reads the method and the test input, runs the code with `sys.settrace`, records each step, prints the reply. Standard library only |
| `sandbox.py` | Starts `harness.py` in a new process or container for each run, and stops it when it takes too long |
| `app.py` | The web service |
| `Dockerfile` | The image for the real sandbox |

### Start it
With Docker, the real sandbox (the default):
```
docker build -t mentorlens-runner runner
cd runner
uvicorn app:app --port 8000
```
Without Docker, for a demo on your own computer with your own code:
```powershell
cd runner
$env:RUNNER_MODE = "local"
uvicorn app:app --port 8000
```
**Local mode is not a sandbox.** It has time and memory limits and refuses files, the network and other programs, but determined code can get around that. It only answers requests from the same computer. Never use it on a shared or public server. Without Docker and without `RUNNER_MODE=local`, `/run` answers 503 and runs nothing.

### What it supports
- One public method in `class Solution`, or one plain function without a class. Helper methods start with `_`, or the names in the test input decide which method is meant.
- Input as `nums = [1,2], k = 3` or as one value per line, in JSON or Python form. `Input:`, a pasted `Output:` line and curly quotes are fine.
- `ListNode` and `TreeNode`, given as lists. The type comes from the hints, from `:type head: ListNode` comments, or from use such as `head.next`.
- Methods that change their first argument and return nothing: that argument is the output.
- The names LeetCode provides (`List`, `deque`, `heappush`, `cache` and so on).

Not yet: design questions with several calls, and problems that need `input()`. These return `UNSUPPORTED` with a reason.

### Limits
5 seconds, 5,000 recorded steps (longer code still runs to its answer), 512 MB (256 MB in Docker), 4 runs at once. In steps, long lists keep 200 items and long text 2,000 characters; the output is never shortened. One built-in call that never ends, such as `sum(range(10**12))`, is stopped without its steps.

## Analysis Service (FastAPI)

A small web service that checks submitted code with static-analysis tools and returns the
findings as structured JSON, so the backend and the AI get real findings along with the code.
Python (Pylint) is the only supported language for now. `app.py` keeps an `ANALYZERS`
table, so another language can be added by writing one function and registering it.

### Install and start
```
cd runner
python -m venv .venv
source .venv/bin/activate        # Windows: .venv\Scripts\activate
pip install -r requirements.txt
uvicorn app:app --reload
```
The service runs at `http://127.0.0.1:8000` (the backend uses 8080).
Swagger UI: `http://127.0.0.1:8000/docs`

### Endpoints

`GET /health` returns `200`:
```json
{"status": "ok", "service": "analysis-service"}
```

`POST /analyze` takes the language and the source code:
```json
{"language": "python", "code": "import os\n\n\ndef add(a, b):\n    return a + b\n"}
```
and returns `200`:
```json
{
  "status": "completed",
  "summary": {
    "issue_count": 3,
    "error_count": 0,
    "warning_count": 1,
    "by_severity": {"convention": 2, "warning": 1}
  },
  "issues": [
    {"line": 1, "column": 0, "severity": "convention", "message": "Missing module docstring",
     "rule_id": "C0114", "symbol": "missing-module-docstring"},
    {"line": 1, "column": 0, "severity": "warning", "message": "Unused import os",
     "rule_id": "W0611", "symbol": "unused-import"},
    {"line": 4, "column": 0, "severity": "convention", "message": "Missing function or method docstring",
     "rule_id": "C0116", "symbol": "missing-function-docstring"}
  ]
}
```
- `severity` is Pylint's category: `convention`, `refactor`, `warning`, `error`, `fatal`.
- `error_count` counts `error` and `fatal`. `warning_count` counts `warning`. `by_severity` counts every category, so nothing is dropped.
- A syntax error in the submitted code is reported as an issue (`syntax-error`), not as an HTTP error.

| Status | When |
| --- | --- |
| `200` | Analysis ran (even if issues were found) |
| `400` | Unsupported `language` (the message lists the supported ones) |
| `422` | Malformed JSON, missing fields, empty or blank `code`, null characters, or code over 200,000 characters |
| `500` | The analysis itself failed or timed out (`{"detail": "Analysis failed."}`). Details go to the server log only |

The code is written to a temporary file that is always deleted, and the file path is never returned in a response.

### Run the tests
```
cd runner
pytest --strict-markers -m "not docker"
```

## Pylint script (command line)
`pylint_script.py` runs Pylint on one Python file and prints the issues as JSON
(`line`, `severity`, `message`, plus `column`, `rule_id`, `symbol`). The API above reuses it.
```
python pylint_script.py samples/sample_code.py
```
On failure (missing file, not a `.py` file, Pylint crash) it prints `{"error": "..."}` and exits 1.

## Run locally
```
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
```

Put your scripts in this folder. The service runs on port 8000 (backend uses 8080).

## Safety
Never run submitted code outside the Docker sandbox on any shared or public server.
