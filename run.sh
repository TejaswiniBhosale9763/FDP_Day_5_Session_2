#!/bin/sh
# Starts the AI dev team.
#   ./run.sh "Library book tracker"                  build, test and open an app
#   ./run.sh --no-launch "Expense tracker"           build and test only
#   ./run.sh --only frontend --app output/<folder>   redo only the frontend (after editing prompts/frontend.md)
HERE="$(cd "$(dirname "$0")" && pwd)"
cd "$HERE" || exit 1
mkdir -p build output
javac -d build -cp "lib/*" src/devteam/*.java || exit 1
exec java -cp "build:lib/*" devteam.DevTeam "$@"
