#!/usr/bin/env bash
# Builds engine/src/main/jniLibs/<abi>/libffmpegJNI.so: Media3's FFmpeg audio decoder (ffmpeg_jni.cc, beside this script) with
# libavcodec and libavutil of librempeg inside it. The built library is checked in, so an ordinary build of the app needs none of this.
#
# The player asks the phone's own decoders first (PlayerFactory), so this plays only what a phone cannot: ALAC, Dolby (AC-3, E-AC-3,
# TrueHD) and DTS. librempeg has a decoder for AC-4 as well, which FFmpeg has not; it is left out, because it ends the whole program
# (av_assert) at data it does not expect, and a damaged file must never do that.
#
# Licence: built with --enable-gpl --enable-version3 and without --enable-agpl (in librempeg only the filters' frame threading and the
# command line tools are AGPL, and neither is built), so the result is under the GNU GPL version 3, as the app is. libavfilter is built
# because librempeg's libavcodec does not configure without it; with --disable-everything there are no filters in it.
#
# Needs git, make, a C compiler for this computer (HOST_CC, gcc by default) and the Android NDK (ANDROID_NDK, or the one pinned below
# in ANDROID_HOME). WORK is where the source goes, ABIS what to build for, JOBS how many compilers run at once.
set -euo pipefail

LIBREMPEG_URL=https://github.com/librempeg/librempeg
LIBREMPEG_COMMIT=8e8b221e207f685119fcfe276ae28c94ff6f5aa0
API=26
DECODERS=ac3,alac,dca,eac3,mlp,truehd

HERE="$(cd "$(dirname "$0")" && pwd)"
ENGINE="$(cd "$HERE/../.." && pwd)"
WORK="${WORK:-$ENGINE/build/ffmpeg}"
NDK="${ANDROID_NDK:-$ANDROID_HOME/ndk/27.0.12077973}"
case "$(uname -s)" in
    Darwin) HOST=darwin-x86_64 ;;
    *) HOST=linux-x86_64 ;;
esac
TC="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
JOBS="${JOBS:-$(getconf _NPROCESSORS_ONLN)}"

SRC="$WORK/librempeg"
if [ ! -d "$SRC/.git" ]; then
    mkdir -p "$SRC"
    git -C "$SRC" init -q
    git -C "$SRC" remote add origin "$LIBREMPEG_URL"
fi
git -C "$SRC" fetch -q --depth 1 origin "$LIBREMPEG_COMMIT"
git -C "$SRC" -c advice.detachedHead=false checkout -q "$LIBREMPEG_COMMIT"

build_abi() {
    local abi=$1 triple=$2 arch=$3 cpu=$4 cflags=$5 options=$6
    local prefix="$WORK/prefix/$abi" out="$ENGINE/src/main/jniLibs/$abi"
    echo "==> $abi"
    cd "$SRC"
    [ -f ffbuild/config.mak ] && make -s distclean >/dev/null 2>&1 || true
    # shellcheck disable=SC2086
    ./configure \
        --prefix="$prefix" \
        --enable-cross-compile --target-os=android --arch="$arch" --cpu="$cpu" \
        --host-cc="${HOST_CC:-gcc}" \
        --cc="$TC/clang" --cxx="$TC/clang++" \
        --ar="$TC/llvm-ar" --nm="$TC/llvm-nm" --ranlib="$TC/llvm-ranlib" --strip="$TC/llvm-strip" \
        --extra-cflags="--target=$triple$API -fPIC -O2 $cflags" \
        --extra-ldflags="--target=$triple$API" \
        --enable-gpl --enable-version3 \
        --enable-static --disable-shared --enable-pic \
        --disable-autodetect --disable-programs --disable-doc \
        --disable-avdevice --disable-avformat --disable-swscale --enable-avfilter \
        --disable-network --disable-everything \
        --enable-decoder="$DECODERS" \
        $options >/dev/null
    make -j"$JOBS" >/dev/null
    make install >/dev/null
    mkdir -p "$out"
    # avcodec and avfilter need each other in librempeg, hence the group.
    "$TC/clang++" --target="$triple$API" -shared -fPIC -O2 -fvisibility=hidden \
        -I"$prefix/include" "$HERE/ffmpeg_jni.cc" -L"$prefix/lib" \
        -Wl,--start-group -lavcodec -lavfilter -lavutil -Wl,--end-group -llog -lm \
        -static-libstdc++ -Wl,--exclude-libs,ALL -Wl,--gc-sections \
        -Wl,-z,max-page-size=16384 -Wl,-soname,libffmpegJNI.so \
        -o "$out/libffmpegJNI.so"
    "$TC/llvm-strip" --strip-unneeded "$out/libffmpegJNI.so"
    echo "    $(wc -c < "$out/libffmpegJNI.so") bytes: $out/libffmpegJNI.so"
}

for abi in ${ABIS:-arm64-v8a}; do
    case $abi in
        arm64-v8a) build_abi arm64-v8a aarch64-linux-android aarch64 armv8-a "" "" ;;
        armeabi-v7a) build_abi armeabi-v7a armv7a-linux-androideabi arm armv7-a "-mfpu=neon -mfloat-abi=softfp" "--enable-neon" ;;
        x86_64) build_abi x86_64 x86_64-linux-android x86_64 x86-64 "" "--disable-x86asm" ;;
        *) echo "unknown ABI $abi" >&2; exit 1 ;;
    esac
done
