#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
BASE=app/src/main/java/io/carromscope/app
if command -v javac >/dev/null; then
  javac -d "$OUT" "$BASE/Physics.java" "$BASE/Vision.java" "$BASE/BoardLocator.java" "$BASE/SceneTracker.java" tests/EngineTest.java
else
  java -m jdk.compiler/com.sun.tools.javac.Main -d "$OUT" "$BASE/Physics.java" "$BASE/Vision.java" "$BASE/BoardLocator.java" "$BASE/SceneTracker.java" tests/EngineTest.java
fi
java -cp "$OUT" io.carromscope.app.EngineTest
