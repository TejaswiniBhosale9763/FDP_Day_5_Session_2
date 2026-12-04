#!/bin/sh
# Runs Maven with the project-only settings and the project-only cache (.m2repo).
# Usage (from any Spring Boot project folder):  /path/to/part2-devteam/mvn.sh -o package
HERE="$(cd "$(dirname "$0")" && pwd)"
exec mvn -s "$HERE/maven-settings.xml" -Dmaven.repo.local="$HERE/.m2repo" "$@"
