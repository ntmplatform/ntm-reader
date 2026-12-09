#!/bin/bash
set -euo pipefail

cd "$(dirname "$0")/../.."
root="$PWD"
ndk="${MOBI_NDK:-$root/.scratch/djvu/android-ndk-r28c}"
source="${MOBI_SOURCE:-$root/.scratch/mobi/libmobi-0.12/src}"
tools="$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin"
if [[ ! -f "$source/mobi.h" && -z "${MOBI_SOURCE:-}" ]]; then
    mkdir -p "$root/.scratch/mobi"
    tar -xzf native/mobi/libmobi-0.12.tar.gz -C "$root/.scratch/mobi"
fi
test -x "$tools/aarch64-linux-android26-clang"
test -f "$source/mobi.h"
for abi in arm64-v8a x86_64; do
    case "$abi" in
        arm64-v8a) target=aarch64-linux-android26 ;;
        x86_64) target=x86_64-linux-android26 ;;
    esac
    output="$root/.scratch/mobi/$abi"
    mkdir -p "$output" "$root/app/src/main/jniLibs/$abi"
    objects=()
    for name in buffer compression debug index memory meta parse_rawml read structure util write; do
        object="$output/$name.o"
        "$tools/$target-clang" -std=c99 -D_GNU_SOURCE -DANDROID -DHAVE_ZLIB=1 '-DPACKAGE_VERSION="0.12"' -fPIC -O2             -I"$source" -c "$source/$name.c" -o "$object"
        objects+=("$object")
    done
    "$tools/$target-clang++" -std=c++17 -fPIC -O2 -I"$source" -c native/mobi/mobi_jni.cpp -o "$output/mobi_jni.o"
    "$tools/$target-clang++" -shared -static-libstdc++ -Wl,--no-undefined -Wl,-z,max-page-size=16384         "${objects[@]}" "$output/mobi_jni.o" -lz -o "$output/libkrasimira_mobi.so"
    "$tools/llvm-strip" --strip-unneeded "$output/libkrasimira_mobi.so"
    cp "$output/libkrasimira_mobi.so" "$root/app/src/main/jniLibs/$abi/"
done
