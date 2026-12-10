#!/usr/bin/env bash
# Инструменты для ПК (нужен только JDK 17+):
#   tools/desktop/run.sh hint  скриншот.jpg ...   — распознать и нарисовать подсказку (*_hint.png рядом)
#   tools/desktop/run.sh sim   [игр] [макс_ходов] — самоигра на случайных фигурах
#   tools/desktop/run.sh tune  [игр] [макс_ходов] [раундов] — подбор весов оценки
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$here/../.."
out="${TMPDIR:-/tmp}/blockhelper-desktop"
mkdir -p "$out"
javac -d "$out" "$root"/app/src/main/java/com/blockhelper/core/*.java "$here"/src/*.java
cmd="${1:-hint}"; shift || true
case "$cmd" in
  hint) java -cp "$out" Harness "$@" ;;
  sim)  java -cp "$out" Sim "$@" ;;
  tune) java -cp "$out" Tune "$@" ;;
  *) echo "неизвестная команда: $cmd" >&2; exit 1 ;;
esac
