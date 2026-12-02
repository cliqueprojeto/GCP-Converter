#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 5 || -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "Uso: ANDROID_NDK_HOME=<NDK r28+> $0 <ABI> <fontes dos motores> <include do Boost> <pasta de build> <motores empacotados>" >&2
  exit 2
fi
abi=$1
case "$abi" in
  arm64-v8a) triple=aarch64-linux-android ;;
  x86_64) triple=x86_64-linux-android ;;
  *) echo "ABI Android não suportada: $abi" >&2; exit 2 ;;
esac
sources=$(realpath "$2")
boost=$(realpath "$3")
mkdir -p "$4" "$5/lib/$abi"
build=$(realpath "$4")
output=$(realpath "$5/lib/$abi")
licenses=$(realpath -m "$5/licenses/wordperfect")
prefix="$build/install"
llvm="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
jobs="${GCP_ANDROID_BUILD_JOBS:-3}"

export CC="$llvm/${triple}29-clang" CXX="$llvm/${triple}29-clang++"
export AR="$llvm/llvm-ar" RANLIB="$llvm/llvm-ranlib" STRIP="$llvm/llvm-strip"
export CPPFLAGS="-I$boost" CXXFLAGS='-O2' LDFLAGS='-static-libstdc++ -Wl,-z,max-page-size=16384'
export PKG_CONFIG_PATH="$prefix/lib/pkgconfig" PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig"
export ZLIB_CFLAGS=' ' ZLIB_LIBS=-lz

configure() {
  local dir=$1 source=$2
  shift 2
  mkdir -p "$dir"
  (cd "$dir" && "$source/configure" --host="$triple" --prefix="$prefix" --enable-static \
    --disable-shared --without-docs --disable-werror "$@" && make -j "$jobs" && make install)
}

configure "$build/revenge" "$sources/librevenge-0.0.5" --disable-tests
configure "$build/wpd" "$sources/libwpd-0.10.3"
"$STRIP" --strip-unneeded -o "$output/libgcp_wpd.so" "$prefix/bin/wpd2html"
mkdir -p "$licenses"
install -m 0644 "$sources/libwpd-0.10.3/COPYING.MPL" "$licenses/libwpd-MPL-2.0.txt"
install -m 0644 "$sources/librevenge-0.0.5/COPYING.MPL" "$licenses/librevenge-MPL-2.0.txt"
