#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 3 || $# -gt 4 ]]; then
  echo "Uso: $0 <debug|release> <motores empacotados> <pasta de saída> [ABI]" >&2
  exit 2
fi

root=$(cd "$(dirname "$0")/.." && pwd)
app="$root/android/app/src/main"
mode=$1
engine=$(realpath "$2")
mkdir -p "$3"
output=$(realpath "$3")
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
tools="$sdk/build-tools/36.0.0"
platform="$sdk/platforms/android-36/android.jar"
if [[ ! -x "$tools/aapt2" || ! -f "$platform" ]]; then
  echo "Instale Android SDK Platform 36 e Build Tools 36.0.0 e defina ANDROID_HOME." >&2
  exit 1
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/res/drawable" "$work/classes" "$work/dex" "$work/apk/assets/licenses"
cp -R "$app/res/"* "$work/res/"
cp "$root/assets/icon.png" "$work/res/drawable/app_icon.png"
node "$root/android/build-icons.cjs" "$work/res/drawable"

variant=()
case "$mode" in
  debug)
    variant=(--debug-mode --rename-manifest-package br.com.gestaoculturalpro.gcpconverter.debug)
    key="$output/.android-debug.keystore"
    if [[ ! -f "$key" ]]; then
      (umask 077; keytool -genkeypair -keystore "$key" -storepass android -keypass android \
       -alias androiddebugkey -dname 'CN=Android Debug,O=Android,C=US' -keyalg RSA -keysize 2048 -validity 10000)
    fi
    signing=(--ks "$key" --ks-key-alias androiddebugkey --ks-pass pass:android)
    filename=GCP-Converter-Android-debug.apk
    ;;
  release)
    : "${GCP_ANDROID_KEYSTORE:?Informe o caminho para a chave oficial de assinatura.}"
    : "${GCP_ANDROID_SIGNING_ALIAS:?Informe o alias da chave oficial.}"
    : "${GCP_ANDROID_STORE_PASSWORD:?Informe a senha do keystore no ambiente seguro.}"
    : "${GCP_ANDROID_KEY_PASSWORD:?Informe a senha da chave no ambiente seguro.}"
    signing=(--ks "$GCP_ANDROID_KEYSTORE" --ks-key-alias "$GCP_ANDROID_SIGNING_ALIAS" \
      --ks-pass env:GCP_ANDROID_STORE_PASSWORD --key-pass env:GCP_ANDROID_KEY_PASSWORD)
    filename=GCP-Converter-Android.apk
    ;;
  *) echo "Modo inválido: $mode" >&2; exit 2 ;;
esac

if [[ $# == 4 ]]; then
  case "$4" in arm64-v8a|x86_64) ;; *) exit 2 ;; esac
  abis=("$4")
else
  abis=(arm64-v8a)
  if [[ -f "$engine/assets/gcp-engine-x86_64.zip" ]]; then abis+=(x86_64); fi
fi
for abi in "${abis[@]}"; do
  mkdir -p "$work/apk/lib/$abi"
  if [[ ! -f "$engine/lib/$abi/libgcp_wpd.so" || ! -f "$engine/lib/$abi/libgcp_iwork.so" ]]; then
    echo "Prepare os leitores WordPerfect e iWork para $abi com android/engine/build-document-tools.sh." >&2
    exit 1
  fi
  cp "$engine/assets/gcp-engine-$abi.zip" "$work/apk/assets/"
  cp "$engine/lib/$abi/"*.so "$work/apk/lib/$abi/"
done
if [[ -d "$engine/licenses" ]]; then cp -R "$engine/licenses/." "$work/apk/assets/licenses/"; fi
cp "$root/"{LICENSE,THIRD_PARTY_NOTICES.md} "$work/apk/assets/licenses/"
mkdir -p "$work/office"
cp "$root/android/engine/office/"{package.json,package-lock.json} "$work/office/"
cp "$root/android/engine/office/MPL-2.0.txt" "$work/apk/assets/licenses/LibreOffice-MPL-2.0.txt"
cp "$root/android/engine/office/BSL-1.0.txt" "$work/apk/assets/licenses/Boost-BSL-1.0.txt"
cp "$root/android/engine/office/iwork-MIT.txt" "$work/apk/assets/licenses/iwork-MIT.txt"
npm ci --prefix "$work/office" --omit=dev --omit=optional --ignore-scripts --no-audit --no-fund
(cd "$work/office" && zip -q -1 -r "$work/apk/assets/gcp-office.zip" package.json node_modules)

node - "$root" "$work/apk/assets/formats.json" <<'NODE'
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const root = process.argv[2];
const formats = require(path.join(root, 'src/shared/formats.js'));
formats.CATEGORIES.ebook.targets.find(format => format.id === 'azw3').tag = 'Kindle KF8';
const scope = { window: {}, document: { documentElement: {} } };
vm.runInNewContext(fs.readFileSync(path.join(root, 'src/js/i18n.js'), 'utf8'), scope);
const i18n = scope.window.I18N;
const presets = {};
for (const [category, source] of Object.entries({
  video: formats.VIDEO_PRESETS, audio: formats.AUDIO_PRESETS, image: formats.IMAGE_PRESETS
})) {
  presets[category] = source.filter(preset => preset.target).map(preset => ({
    ...preset, label: i18n.t('preset.' + preset.id)
  }));
}
fs.writeFileSync(process.argv[3], JSON.stringify({ categories: formats.CATEGORIES, presets }));
NODE

"$root/android/engine/fetch-document-dependencies.sh" "$output/.document-dependencies"
dependencies=("$output"/.document-dependencies/*.jar)
classpath="$platform:$engine/javet.jar"
for dependency in "${dependencies[@]}"; do classpath="$classpath:$dependency"; done
find "$app/java" "$root/android/engine/src/main/java" -name '*.java' > "$work/sources"
javac --release 11 -classpath "$classpath" -d "$work/classes" @"$work/sources"
jar cf "$work/app.jar" -C "$work/classes" .
"$tools/d8" --lib "$platform" --min-api 29 --output "$work/dex" "$work/app.jar" "$engine/javet.jar" "${dependencies[@]}"
cp "$work"/dex/classes*.dex "$work/apk/"

python3 - "$work/apk" "${dependencies[@]}" <<'PY'
from pathlib import Path
from zipfile import ZipFile
import sys

apk = Path(sys.argv[1])
for library in map(Path, sys.argv[2:]):
    with ZipFile(library) as archive:
        for entry in archive.infolist():
            resource = Path(entry.filename)
            if entry.is_dir() or resource.suffix == '.class' or resource.is_absolute() or '..' in resource.parts:
                continue
            if entry.filename.startswith(('com/', 'org/', 'META-INF/services/')):
                destination = apk / resource
            elif resource.name.upper().startswith(('LICENSE', 'NOTICE')):
                destination = apk / 'assets' / 'licenses' / library.stem / resource.name
            else:
                continue
            destination.parent.mkdir(parents=True, exist_ok=True)
            data = archive.read(entry)
            if destination.is_file() and entry.filename.startswith('META-INF/services/'):
                data = b'\n'.join(dict.fromkeys(destination.read_bytes().splitlines() + data.splitlines())) + b'\n'
            destination.write_bytes(data)
PY

"$tools/aapt2" compile --dir "$work/res" -o "$work/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest "$app/AndroidManifest.xml" "${variant[@]}" \
  -o "$work/unsigned.apk" "$work/resources.zip"
(cd "$work/apk" && zip -1 -q -r "$work/unsigned.apk" .)
"$tools/zipalign" -P 16 -f 4 "$work/unsigned.apk" "$work/aligned.apk"
"$tools/apksigner" sign "${signing[@]}" --v4-signing-enabled false \
  --out "$work/signed.apk" "$work/aligned.apk"
"$tools/apksigner" verify "$work/signed.apk"
mv "$work/signed.apk" "$output/$filename"
printf '%s\n' "$output/$filename"
