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
# fflate's JavaScript ZIP decoder produced invalid EPUB entries in the embedded
# Android runtime. Keep its central-directory reader and use Node's native zlib
# for the compressed entries. Match the locked implementation during staging.
node - "$stage" <<'NODE'
const fs = require('node:fs');
const path = require('node:path');
const zip = path.join(process.argv[2], 'node_modules/fflate/lib/node.cjs');
const source = fs.readFileSync(zip, 'utf8');
const original = 'files[fn] = inflateSync(data.subarray(b, b + sc), { out: new u8(su) });';
if (source.split(original).length !== 2) {
  throw new Error('A implementação de unzipSync mudou. Reveja a integração do zlib no Android.');
}
const native = `{
                const expanded = require('node:zlib').inflateRawSync(data.subarray(b, b + sc), {
                    maxOutputLength: Math.max(su, 1)
                });
                if (expanded.length !== su) err(13, 'invalid decompressed ZIP entry size');
                files[fn] = new u8(expanded.buffer, expanded.byteOffset, expanded.byteLength);
            }`;
fs.writeFileSync(zip, source.replace(original, native));
NODE
mkdir -p "$stage/android/engine" "$stage/electron" "$stage/src"
cp "$root/android/engine/"{runtime.cjs,legacy-office.cjs,legacy-office-worker.cjs,palm-books.cjs,lrf.cjs,azw3.cjs,kf8-index.cjs} "$stage/android/engine/"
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
