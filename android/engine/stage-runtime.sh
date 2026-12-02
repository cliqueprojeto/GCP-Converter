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
cp "$root/"{package.json,package-lock.json,LICENSE,THIRD_PARTY_NOTICES.md} "$stage/"
npm ci --prefix "$stage" --omit=dev --ignore-scripts --no-audit --no-fund --os=android --cpu="$2"
mkdir -p "$stage/android/engine" "$stage/electron" "$stage/src"
cp "$root/android/engine/"{runtime.cjs,legacy-office.cjs,legacy-office-worker.cjs,palm-books.cjs,azw3.cjs,kf8-index.cjs} "$stage/android/engine/"
cp -R "$root/electron/engines" "$stage/electron/"
cp "$root/electron/jobs.js" "$stage/electron/"
cp -R "$root/src/engine" "$root/src/shared" "$stage/src/"
dom="$stage/android/engine/dom"
mkdir -p "$dom"
cp "$root/android/engine/dom/"{index.cjs,package.json,package-lock.json} "$dom/"
npm ci --prefix "$dom" --ignore-scripts --omit=optional --no-audit --no-fund --os=android --cpu="$2"
djvu="$stage/android/engine/djvu"
mkdir -p "$djvu"
cp "$root/android/engine/djvu/"{index.cjs,package.json,package-lock.json} "$djvu/"
npm ci --prefix "$djvu" --ignore-scripts --omit=optional --no-audit --no-fund --os=android --cpu="$2"
"$root/node_modules/.bin/esbuild" "$root/src/engine/reader.mjs" --bundle --platform=browser --format=iife \
  --outfile="$dom/reader.bundle.js"
