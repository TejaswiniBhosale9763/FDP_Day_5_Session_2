# Test results (Phase 4, 3 Dec 2026)

Machine: MacBook, 16 GB RAM, model `qwen3.5:9b` (thinking off), Ollama 0.40.19, Spring Boot 4.0.10, Vite 8 / React 19.

## Part 2: AI dev team, 7-app matrix (`./run.sh --no-launch "<idea>"`)

| # | Idea | Entity | Result | Time | Fix rounds |
|---|---|---|---|---|---|
| 1 | Library book tracker | Book | ✅ | 92 s | 1 (compile error: `List` vs `Book[]`, fixed) |
| 2 | Student feedback portal | CourseFeedback | ✅ | 85 s | 0 |
| 3 | Expense tracker for students | Expense | ✅ | 110 s | 0 |
| 4 | Event registration for a tech fest | Registration | ✅ | 108 s | 0 |
| 5 | Recipe book | Recipe | ✅ | 119 s | 0 |
| 6 | Gym workout log *(surprise)* | WorkoutSet | ✅ | 101 s | 0 |
| 7 | Pet adoption board *(surprise)* | Adoption | ✅ | 113 s | 0 |

**7 / 7 passed all 7 QA checks** (compile, start, API contract tests, vite build, api.js against the
real backend, App.jsx render check, App.jsx contract checks). Target was 4 / 5.

Also tested: full launch (`./run.sh "Recipe book ..."`: page and API live on :5173, Ctrl+C frees both
ports) and the live twist (`--only frontend`, 42 s).

**Demo tip:** "Library book tracker" reliably hits one compile error that QA catches and the backend
agent fixes. That makes it a good first live demo, because the audience sees the feedback loop.

## Part 1: single agent (`Step4Agent.java --auto`)

| Runs | Result | Time |
|---|---|---|
| 5 (initial) + 2 (re-test) | 7 / 7 fixed both bugs, tests untouched | 45 to 75 s; one outlier of 214 s |

The 214 s outlier happened while macOS was swapping (3.4 GB swap in use).
**On the day: restart the Mac and close other apps** so the 7.8 GB model stays in memory.

## Manual checks (by the presenter)
- ✅ Full run with Wi-Fi switched off: `./run.sh "Student feedback portal"` built and opened the app.
- ✅ Generated app clicked through in a real browser: it works.
