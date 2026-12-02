#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 5 ]]; then
  echo "Uso: $0 <arm64-v8a|x86_64> <Javet AAR> <staging do runtime> <FFmpeg Android> <pasta de empacotamento>" >&2
  exit 2
fi
abi=$1
aar=$2
runtime=$3
ffmpeg=$4
output=$(realpath -m "$5")
javet=libjavet-node-android-i18n.v.6.0.4.so
case "$abi" in
  arm64-v8a) machine=AArch64 ;;
  x86_64) machine='Advanced Micro Devices X86-64' ;;
  *) echo "ABI Android não suportada: $abi" >&2; exit 2 ;;
esac

printf 'd56d382149345a14d1045a570259113169f124e9b8bbad8bdc23983bc37bd293  %s\n' "$aar" |
  sha256sum --check --status
readelf -h "$ffmpeg" | awk -F: -v expected="$machine" '
  /Machine:/ { sub(/^[[:space:]]+/, "", $2); found = $2 == expected }
  END { exit !found }
'
readelf -lW "$ffmpeg" | awk '
  /Requesting program interpreter: \/system\/bin\/linker64/ { found = 1 }
  END { exit !found }
'

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
unzip -p "$aar" classes.jar > "$work/javet.jar"
unzip -p "$aar" "jni/$abi/$javet" > "$work/$javet"
install -m 0755 "$ffmpeg" "$work/libgcp_ffmpeg.so"
if [[ "$abi" == arm64-v8a ]]; then
  cp "$runtime/node_modules/@napi-rs/canvas-android-arm64/skia.android-arm64.node" "$work/libgcp_canvas.so"
  # Android loads JNI libraries into a local linker group. Resolve the canvas
  # add-on's N-API imports via an explicit dependency on the bundled Node.
  patchelf --page-size 16384 --set-soname libgcp_canvas.so --add-needed "$javet" "$work/libgcp_canvas.so"
fi
for binary in "$work"/*.so; do
  readelf -lW "$binary" | awk '
    $1 == "LOAD" { seen = 1; if ($NF != "0x4000" && $NF != "0x10000") bad = 1 }
    END { exit !(seen && !bad) }
  '
done

archive="$work/gcp-engine-$abi.zip"
(
  cd "$runtime"
  zip -q -r "$archive" android electron src node_modules LICENSE THIRD_PARTY_NOTICES.md \
    -x 'node_modules/@napi-rs/canvas-android-arm64/*.node'
)
mkdir -p "$output/lib/$abi" "$output/assets" "$output/licenses/javet"
for license in LICENSE LICENSE.node LICENSE.v8; do
  unzip -p "$aar" "META-INF/$license" > "$output/licenses/javet/$license"
done
install -m 0644 "$work/javet.jar" "$output/javet.jar"
install -m 0644 "$archive" "$output/assets/"
install -m 0755 "$work"/*.so "$output/lib/$abi/"
