#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
if command -v javac >/dev/null; then compiler=(javac); else compiler=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
"${compiler[@]}" -encoding UTF-8 -d "$tmp" app/src/main/java/uz/localnote/AudioMath.java app/src/main/java/uz/localnote/UzbekCyrillic.java tests/CoreTest.java
java -cp "$tmp" uz.localnote.CoreTest
