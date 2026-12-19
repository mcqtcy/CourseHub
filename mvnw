#!/usr/bin/env bash
# CourseHub Maven wrapper (Linux/macOS): MAVEN_CMD / PATH / MAVEN_HOME
set -e
if [ -n "${MAVEN_CMD:-}" ] && [ -x "${MAVEN_CMD}" ]; then
  exec "${MAVEN_CMD}" "$@"
fi
if command -v mvn >/dev/null 2>&1; then
  exec mvn "$@"
fi
if [ -n "${MAVEN_HOME:-}" ] && [ -x "${MAVEN_HOME}/bin/mvn" ]; then
  exec "${MAVEN_HOME}/bin/mvn" "$@"
fi
echo "Maven not found. Set MAVEN_CMD=/path/to/mvn or add mvn to PATH." >&2
exit 1
