#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 5 || -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "Uso: ANDROID_NDK_HOME=<NDK r28+> $0 <ABI> <fontes dos motores> <cabeçalhos Boost/GLM/mdds> <pasta de build> <motores empacotados>" >&2
  exit 2
fi
abi=$1
case "$abi" in
  arm64-v8a) triple=aarch64-linux-android ;;
  x86_64) triple=x86_64-linux-android ;;
  *) echo "ABI Android não suportada: $abi" >&2; exit 2 ;;
esac
sources=$(realpath "$2")
headers=$(realpath "$3")
root=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$4" "$5/lib/$abi"
build=$(realpath "$4")
output=$(realpath "$5/lib/$abi")
licenses=$(realpath -m "$5/licenses/document-import")
prefix="$build/install"
llvm="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
jobs="${GCP_ANDROID_BUILD_JOBS:-3}"

export CC="$llvm/${triple}29-clang" CXX="$llvm/${triple}29-clang++"
export AR="$llvm/llvm-ar" RANLIB="$llvm/llvm-ranlib" STRIP="$llvm/llvm-strip"
export CPPFLAGS="-I$headers" CXXFLAGS='-O2' LDFLAGS='-static-libstdc++ -Wl,-z,max-page-size=16384'
export PKG_CONFIG_PATH="$prefix/lib/pkgconfig" PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig"
export ZLIB_CFLAGS=' ' ZLIB_LIBS=-lz
export MDDS_CFLAGS="-I$headers/mdds-2.1" MDDS_LIBS=' '

configure() {
  local dir=$1 source=$2
  shift 2
  mkdir -p "$dir"
  (cd "$dir" && "$source/configure" --host="$triple" --prefix="$prefix" --enable-static \
    --disable-shared "$@" && make -j "$jobs" && make install)
}

configure "$build/revenge" "$sources/librevenge-0.0.5" --disable-tests --without-docs --disable-werror
configure "$build/wpd" "$sources/libwpd-0.10.3" --without-docs --disable-werror
"$STRIP" --strip-unneeded -o "$output/libgcp_wpd.so" "$prefix/bin/wpd2html"

xml_source=("$sources"/libxml2-*)
configure "$build/xml2" "${xml_source[0]}" --without-python --without-iconv --without-lzma \
  --without-zlib --without-http --without-ftp --without-modules
configure "$build/odfgen" "$sources/libodfgen-0.1.8" --without-docs --disable-werror
configure "$build/etonyek" "$sources/libetonyek-0.1.12" --without-liblangtag --without-docs \
  --without-tools --disable-werror --disable-tests
serializer="$sources/libodfgen-0.1.8/test"
"$CXX" -O2 -static-libstdc++ -Wl,-z,max-page-size=16384 \
  -I"$serializer" -I"$prefix/include/libetonyek-0.1" -I"$prefix/include/libodfgen-0.1" \
  -I"$prefix/include/librevenge-0.0" "$root/iwork.cpp" "$serializer/StringDocumentHandler.cxx" \
  -L"$prefix/lib" -letonyek-0.1 -lodfgen-0.1 -lrevenge-stream-0.0 -lrevenge-0.0 -lxml2 -lz \
  -o "$build/iwork"
"$STRIP" --strip-unneeded -o "$output/libgcp_iwork.so" "$build/iwork"

mkdir -p "$licenses"
install -m 0644 "$sources/libwpd-0.10.3/COPYING.MPL" "$licenses/libwpd-MPL-2.0.txt"
install -m 0644 "$sources/librevenge-0.0.5/COPYING.MPL" "$licenses/librevenge-MPL-2.0.txt"
install -m 0644 "$sources/libetonyek-0.1.12/COPYING" "$licenses/libetonyek-MPL-2.0.txt"
install -m 0644 "$sources/libodfgen-0.1.8/COPYING.MPL" "$licenses/libodfgen-MPL-2.0.txt"
install -m 0644 "${xml_source[0]}/Copyright" "$licenses/libxml2-Copyright.txt"
