#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 ]]; then
  echo "Uso: $0 <pasta de staging nova> <arm64|x64>" >&2
  exit 2
fi
root=$(cd "$(dirname "$0")/../.." && pwd)
stage=$1
case "$2" in
  arm64|x64) ;;
  *) echo "Arquitetura não suportada: $2" >&2; exit 2 ;;
esac

mkdir "$stage"
cp "$root/package.json" "$root/package-lock.json" "$stage/"
npm ci --prefix "$stage" --omit=dev --ignore-scripts --no-audit --no-fund --os=android --cpu="$2"
mkdir -p "$stage/android/engine" "$stage/electron" "$stage/src"
cp "$root/android/engine/runtime.cjs" "$stage/android/engine/"
cp -R "$root/electron/engines" "$stage/electron/"
cp -R "$root/src/engine" "$root/src/shared" "$stage/src/"
