# Troubleshooting

## Before you start
| Symptom | Cause | Fix |
|---|---|---|
| `Ollama is not running or model qwen3.5:9b is not pulled` | Ollama server stopped, or model missing | `brew services start ollama` (or open the Ollama app), then `ollama pull qwen3.5:9b` |
| `Port 8080 is in use` / `Port 5173 is in use` | A previous run (or another app) is still running | `lsof -nP -i tcp:8080 -i tcp:5173` to find it, then stop it |
| `.m2repo is missing` | Backend dependencies not downloaded yet | `cd templates/backend && ../../mvn.sh -B -q package -DskipTests` (needs internet once) |
| `templates/frontend/node_modules is missing` | Frontend dependencies not installed | `cd templates/frontend && npm install` (needs internet once) |
| First agent call takes 15+ seconds | The model is loading into memory | Warm it up before the session: `ollama run qwen3.5:9b "hi"` |

## Maven
| Symptom | Cause | Fix |
|---|---|---|
| `HTTP Status: 401` from a company registry | Your `~/.m2/settings.xml` sends downloads through a registry that needs a login | Always build through `./mvn.sh`. It uses `maven-settings.xml` (Maven Central) and the project cache `.m2repo`, and never reads `~/.m2/settings.xml` |
| `Could not resolve ... (offline)` | Something new is needed that is not in `.m2repo` | Run the same command once **without** `-o` while online |

## During a run
| Symptom | Cause | What happens / what to do |
|---|---|---|
| `✖ mvn compile` followed by `↩ QA report sent back to Backend` | The model wrote code that does not compile (most common: `List` vs array in the controller) | Normal. The fix loop repairs it, usually in 1 round. **Good teaching moment on stage** |
| `✖ vite build ... Could not resolve './something.js'` | The frontend agent imported a file that does not exist | Normal. Fixed by the loop |
| `Frontend still failing after 3 fix rounds` | The model keeps making the same mistake | Open `output/<app>/transcript.md` to see what it was told and what it answered. Re-run; results vary from run to run |
| `The architect could not produce a valid design` | The idea is too vague or too big | Rephrase as one kind of thing to keep track of, e.g. "Gym workout log" instead of "Fitness platform" |
| `The React dev server did not start` | Vite crashed | See `output/<app>/frontend.log` |
| The app opens but looks empty | It starts with an empty in-memory database | Add an item with the form. Data is wiped on every restart (H2 in-memory) |

## Useful files after a run (`output/<app>/`)
- `contract.json`: the architect's design that every agent built against
- `transcript.md`: every prompt and every answer, in order ("what the agents said to each other")
- `backend.log`, `frontend.log`: server logs
- `backend/`, `frontend/`: the complete generated app; open it in your IDE

## Known limits (worth saying out loud in the session)
- One entity, CRUD only. No login, no relations between tables, no file uploads.
- A small local model makes mistakes; the QA loop catches most of them, not all.
  The automated checks do not cover visual layout.
- Generation takes 1 to 3 minutes on a 16 GB Mac. A cloud model would be faster and smarter,
  but not free, private or offline.
