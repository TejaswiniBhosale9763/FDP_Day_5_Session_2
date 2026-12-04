# Part 2: The AI Dev Team

Four agents build a complete **Spring Boot 4 + React 19** app from one sentence:

```
💡 idea ─► 🏛 Architect ─► contract.json ─► ⚙️ Backend (Entity, Repository, Controller)
                                          └► 🎨 Frontend (api.js, App.jsx)
          🧪 QA: compile ► start ► API tests ► build ► run api.js ► render App.jsx ► contract checks
               │
               └─ any failure: the exact errors go back to the agent that wrote the code (max 3 rounds)
```

## Requirements
macOS or Linux (Windows: use WSL), JDK 21+, Maven 3.9+, Node.js 20+, Ollama with `qwen3.5:9b`.

## One-time setup (needs internet)
```
cd part2-devteam
cd templates/backend  && ../../mvn.sh -B -q package -DskipTests && cd ../..
cd templates/frontend && npm install && cd ../..
```
After this, everything works offline.
`mvn.sh` uses its own settings (`maven-settings.xml`, Maven Central) and its own cache (`.m2repo`),
so it never touches your `~/.m2/settings.xml`.

## Run
```
./run.sh "Library book tracker"                     build, test and open the app in your browser
./run.sh --no-launch "Expense tracker"              build and test only
./run.sh --no-open "Recipe book"                    start the app without opening the browser
./run.sh --only frontend --app output/<folder>      rebuild only the frontend (after editing prompts/frontend.md)
```
Press **Ctrl+C** to stop the app.

## Where to look
| Path | What it is |
|---|---|
| `prompts/*.md` | Each agent's job description. Edit them and see how the result changes |
| `src/devteam/DevTeam.java` | The orchestrator: the whole pipeline in one readable file |
| `src/devteam/QaRunner.java` | The QA checks (real tools, no AI) |
| `output/<app>/contract.json` | The architect's design that everyone built against |
| `output/<app>/transcript.md` | Every prompt and answer: "what the agents said to each other" |
| `backup/start.sh` | A hand-written reference app, for when you need a guaranteed demo |
| `docs/` | Test results and troubleshooting |

## Limits
One entity, CRUD only, in-memory database (wiped on restart). Generated code is checked automatically,
but small local models still make mistakes, so read the code before you trust it.
