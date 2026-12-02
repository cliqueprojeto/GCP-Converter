#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 4 || -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "Uso: ANDROID_NDK_HOME=<NDK r28+> $0 <arm64-v8a|x86_64> <fontes FFmpeg> <prefixo dos codecs Android> <pasta de saída>" >&2
  exit 2
fi

case "$1" in
  arm64-v8a) arch=aarch64 ;;
  x86_64) arch=x86_64 ;;
  *) echo "ABI Android não suportada: $1" >&2; exit 2 ;;
esac

src=$(realpath "$2")
codecs=$(realpath "$3")
mkdir -p "$4"
output=$(realpath "$4")
ndk=$(realpath "$ANDROID_NDK_HOME")
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
target="${arch}-linux-android29"

export PKG_CONFIG_PATH=
export PKG_CONFIG_LIBDIR="$codecs/lib/pkgconfig:$codecs/share/pkgconfig"
for dependency in x264 x265 vpx aom opus vorbis vorbisenc libwebp libwebpmux; do
  if ! pkg-config --exists "$dependency"; then
    echo "Codec Android ausente no prefixo: $dependency" >&2
    exit 1
  fi
done
for library in x264 x265 vpx aom opus vorbis vorbisenc mp3lame webp webpmux opencore-amrnb; do
  if [[ ! -f "$codecs/lib/lib$library.a" ]]; then
    echo "Biblioteca estática Android ausente: lib$library.a" >&2
    exit 1
  fi
done

build=$(mktemp -d)
trap 'rm -rf "$build"' EXIT
cd "$build"
config=()
if [[ "$arch" == x86_64 ]]; then config+=(--disable-x86asm); fi

"$src/configure" \
  --target-os=android --arch="$arch" --enable-cross-compile \
  --cc="$tools/$target-clang" --cxx="$tools/$target-clang++" \
  --ar="$tools/llvm-ar" --nm="$tools/llvm-nm" --strip="$tools/llvm-strip" \
  --pkg-config-flags=--static --extra-cflags="-I$codecs/include" \
  --extra-ldflags="-L$codecs/lib -Wl,-z,max-page-size=16384" \
  --disable-autodetect --enable-zlib --enable-gpl --enable-version3 \
  --enable-libx264 --enable-libx265 --enable-libvpx --enable-libaom \
  --enable-libopus --enable-libvorbis --enable-libmp3lame --enable-libwebp --enable-libopencore-amrnb \
  --disable-doc --disable-debug --disable-ffplay --disable-ffprobe "${config[@]}"
if ! grep -qx '#define CONFIG_LIBWEBP_ANIM_ENCODER 1' config_components.h; then
  echo "A biblioteca WebP animada não foi habilitada." >&2
  exit 1
fi
make -j "${GCP_ANDROID_BUILD_JOBS:-4}"

# The Android package manager extracts native libraries to an executable,
# read-only directory. Keep the PIE executable there alongside JNI libraries.
readelf -lW ffmpeg | awk '
  /Requesting program interpreter: \/system\/bin\/linker64/ { android = 1 }
  $1 == "LOAD" { segments++; if ($NF != "0x4000" && $NF != "0x10000") bad = 1 }
  END { exit !(android && segments && !bad) }
'
install -m 0755 ffmpeg "$output/libgcp_ffmpeg.so"
