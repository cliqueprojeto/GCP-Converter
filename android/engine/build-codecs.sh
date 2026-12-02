#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 4 || -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "Uso: ANDROID_NDK_HOME=<NDK r28+> $0 <arm64-v8a|x86_64> <fontes dos codecs> <pasta de build> <prefixo de instalação>" >&2
  exit 2
fi
abi=$1
case "$abi" in
  arm64-v8a) triple=aarch64-linux-android; vpx_target=arm64-android-gcc ;;
  x86_64) triple=x86_64-linux-android; vpx_target=x86_64-android-gcc ;;
  *) echo "ABI Android não suportada: $abi" >&2; exit 2 ;;
esac
sources=$(realpath "$2")
mkdir -p "$3" "$4"
build=$(realpath "$3")
prefix=$(realpath "$4")
ndk=$(realpath "$ANDROID_NDK_HOME")

jobs="${GCP_ANDROID_BUILD_JOBS:-3}"
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CC="$llvm/${triple}29-clang" CXX="$llvm/${triple}29-clang++"
export AR="$llvm/llvm-ar" RANLIB="$llvm/llvm-ranlib" NM="$llvm/llvm-nm" STRIP="$llvm/llvm-strip"
export CFLAGS="-O2 -fPIC" CXXFLAGS="-O2 -fPIC"
export PKG_CONFIG_PATH="$prefix/lib/pkgconfig" PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig"
export CPPFLAGS="-I$prefix/include" LDFLAGS="-L$prefix/lib"
configure() {
  local src=$1
  shift
  local dir="$build/${src##*/}"
  mkdir -p "$dir"
  (cd "$dir" && "$src/configure" --host="$triple" --prefix="$prefix" --disable-shared --enable-static "$@" && make -j "$jobs" && make install)
}
cmake_build() {
  local name=$1 src=$2
  shift 2
  local dir="$build/$name"
  cmake -S "$src" -B "$dir" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF \
    -DCMAKE_INSTALL_PREFIX="$prefix" -DCMAKE_INSTALL_LIBDIR=lib "$@"
  cmake --build "$dir" --parallel "$jobs"
  cmake --install "$dir"
}
configure "$sources"/libogg-*
configure "$sources"/libvorbis-*
configure "$sources"/opus-* --disable-extra-programs --disable-doc
configure "$sources"/lame-* --disable-frontend
configure "$sources"/opencore-amr-*
configure "$sources"/libwebp-* --disable-sdl --disable-gl --disable-png --disable-jpeg --disable-tiff --disable-gif

dir="$build/x264"
mkdir -p "$dir"
(cd "$dir" && "$sources"/x264-*/configure --host="$triple" --prefix="$prefix" --enable-static --disable-cli --enable-pic && make -j "$jobs" && make install)
dir="$build/libvpx"
mkdir -p "$dir"
(cd "$dir" && "$sources"/libvpx-*/configure --target="$vpx_target" --prefix="$prefix" --enable-pic --disable-examples --disable-tools --disable-docs --disable-unit-tests && make -j "$jobs" && make install)
cmake_build aom "$sources"/aom-* -DENABLE_TESTS=OFF -DENABLE_TOOLS=OFF -DENABLE_DOCS=OFF -DENABLE_EXAMPLES=OFF
cmake_build x265 "$sources"/x265-*/source -DENABLE_CLI=OFF -DENABLE_SHARED=OFF -DENABLE_ASSEMBLY=OFF

# x265 emits invalid -l-l:libunwind flags in its generated Android pkg-config file.
# Record its static C++ runtime and Android unwind dependencies explicitly.
sed -i 's/^Libs.private:.*/Libs.private: -lc++_static -lc++abi -lm -l:libunwind.a -ldl/' "$prefix/lib/pkgconfig/x265.pc"
