#!/bin/sh
# Build libavfilter with the few audio filters the player uses (guide vocal on one side, two-track mix).
# The one in the libmpv package has every filter disabled; this one takes its place.
# usage: avfilter/build.sh ABI...        needs git, make and ANDROID_NDK_HOME
set -eu
VERSION=n9.0.2 # must be the FFmpeg inside dev.jdtech.mpv:libmpv, see app/build.gradle.kts
here=$(cd "$(dirname "$0")" && pwd)
src=$here/build/ffmpeg-$VERSION
bin=$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin)
[ -f "$src/configure" ] || git -c advice.detachedHead=false clone -q --depth 1 -b $VERSION https://github.com/FFmpeg/FFmpeg "$src"

for abi in "$@"; do
    case $abi in
        armeabi-v7a) cc=armv7a-linux-androideabi26 arch="arm --cpu=armv7-a" ;;
        arm64-v8a) cc=aarch64-linux-android26 arch=aarch64 ;;
        x86_64) cc=x86_64-linux-android26 arch="x86_64 --disable-x86asm" ;;
        *) echo "unknown ABI $abi" >&2; exit 1 ;;
    esac
    out=$here/libs/$abi
    [ -f "$out/libavfilter.so" ] && continue
    mkdir -p "$here/build/$abi" "$out"
    cd "$here/build/$abi"
    # shellcheck disable=SC2086 # $arch is several words
    "$src/configure" --target-os=android --enable-cross-compile --arch=$arch --cc="$bin/$cc-clang" \
        --nm="$bin/llvm-nm" --ar="$bin/llvm-ar" --ranlib="$bin/llvm-ranlib" --strip="$bin/llvm-strip" \
        --extra-ldflags=-Wl,-z,max-page-size=16384 --disable-static --enable-shared --disable-everything --disable-autodetect \
        --disable-programs --disable-doc --disable-avcodec --disable-avformat --disable-avdevice --disable-swscale \
        --enable-filter=pan,amix,volume,aresample,aformat,anull >configure.log
    make -s -j"$(nproc)" libavfilter/libavfilter.so
    "$bin/llvm-strip" -o "$out/libavfilter.so" libavfilter/libavfilter.so
done
