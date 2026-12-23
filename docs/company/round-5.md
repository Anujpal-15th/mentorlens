# Round 5: code review and security audit (23 Dec)

Anuj asked for a full review and audit, with everything found fixed and then merged. One agent reviewed the code, one audited security, both on a clean copy of `main`.

## Code review
| Found | Fixed by |
|---|---|
| A correct run of more than 5,000 steps was marked as failed | Recording stops, the code runs on to its answer, and `TRUNCATED` can pass |
| A returned linked list that loops passed as correct | It is an error now, and so is an endless tree |
| AI fill-in replaced what the student typed while waiting | Nothing is filled in or submitted when the form changed |
| The replay showed the wrong moment of the correct run when line counts differ | `firstDifference.correctStep` lines the two up |
| Text answers over 2,000 characters were cut, so they always failed | Outputs are never cut |
| Graph questions (`Node`) looked like the student's crash | Reported as not supported |
| A forgotten `return` showed the input as the output | Only a changed argument counts, unless `-> None` is declared |
| A model picked on first use was never saved | Saved for the key's owner |
| Finding a test had no overall time limit | It stops trying inputs after 30 seconds |

## Security audit
| Found | Fixed by |
|---|---|
| Code could write a fake reply through `random._os` | System calls are removed before the code runs |
| The file and network guard had an off switch in a reachable frame | No switch; code that names frame internals is refused |
| Output written directly had no size limit | The runner reads at most 5 MB and stops the process |
| A web page could reach the local runner by pointing its own name at 127.0.0.1 (found while checking the audit) | Local mode checks the host name |
| Pages had no content policy | Each page has one; no inline scripts |
| The server answered the whole network | Listens on this computer only; `SERVER_ADDRESS` changes it |
| Python packages and GitHub Actions were not pinned, Dependabot skipped `/runner` | Pinned, and Dependabot covers them |

**Accepted limit.** Code running inside Python can always tamper with its own process, so a determined student could still fake their own result. It affects only that student. Docker mode protects the computer; local mode is for your own code only.

## Interface
- Nav bar: one row, underline on the bar's edge, account menu with the email and Log out.
- Dashboard says Solved, Needs work or Not finished, instead of a green "Done" for wrong code.
- The result page shows the student's code in any browser: it comes with the reply (`submitted`) and is no longer kept in the browser.
