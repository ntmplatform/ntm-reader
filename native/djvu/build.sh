#!/bin/bash
set -euo pipefail

cd "$(dirname "$0")/../.."
ndk="${DJVU_NDK:-$PWD/.scratch/djvu/android-ndk-r28c}"
source="${DJVU_SOURCE:-$PWD/.scratch/djvu/djvulibre-3.5.30.1/libdjvu}"
root="$PWD"
tools="$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin"
test -x "$tools/aarch64-linux-android26-clang++"
test -f "$source/ddjvuapi.h"
flags=(-std=c++17 -O2 -fPIC -fvisibility=hidden -DNDEBUG -DAUTOCONF -DUNIX
    -DHAVE_NAMESPACES=1 -DHAVE_PTHREAD=1 -DHAVE_STDINCLUDES=1 -DHAVE_WCHAR_H=1
    -DHAS_WCHAR=1 -DHAS_WCTYPE=1 -DHAS_MBSTATE=1 -DHAVE_WCHAR_T=1 -DHAVE_MBSTATE_T=1 -DHAVE_DIRENT_H=1 -DHAVE_SYS_TIME_H=1
    -DHAVE_WCTYPE_H=1 -DHAVE_SYS_MMAN_H=1 -DHAVE_SCHED_H=1 -DHAVE_STDINT_H=1
    -DHAVE_INTTYPES_H=1 -DHAVE_VSNPRINTF=1 -DHAVE_SNPRINTF=1 -DHAVE_STRERROR=1
    -DHAVE_ISWSPACE=1 -DHAVE_WCRTOMB=1 -DHAVE_GETPWUID=1 -DHAVE_SETENV=1
    -DHAVE_MKSTEMP=1 -DHAVE_GETTIMEOFDAY=1 -DHAVE_LONG_LONG_INT=1
    -DHAVE_CPUID_H=1 '-DDJVULIBRE_VERSION="3.5.30.1"' '-DDIR_DATADIR=""')
for abi in arm64-v8a x86_64; do
    case "$abi" in
        arm64-v8a) target=aarch64-linux-android26 ;;
        x86_64) target=x86_64-linux-android26 ;;
    esac
    compiler="$tools/$target-clang++"
    output="$root/.scratch/djvu/$abi"
    mkdir -p "$output" "$root/app/src/main/jniLibs/$abi"
    files=()
    jobs=()
    for file in "$source"/*.cpp "$root/native/djvu/djvu_jni.cpp"; do
        object="$output/$(basename "${file%.cpp}").o"
        files+=("$object")
        if [[ ! -f "$object" || "$file" -nt "$object" || "$root/native/djvu/build.sh" -nt "$object" ]]; then
            "$compiler" "${flags[@]}" -I"$source" -c "$file" -o "$object" &
            jobs+=("$!")
            if (( ${#jobs[@]} >= 6 )); then
                for job in "${jobs[@]}"; do wait "$job"; done
                jobs=()
            fi
        fi
    done
    for job in "${jobs[@]}"; do wait "$job"; done
    "$compiler" -shared -static-libstdc++ -Wl,--no-undefined -Wl,-z,max-page-size=16384 "${files[@]}" -o "$output/libkrasimira_djvu.so"
    "$tools/llvm-strip" --strip-unneeded "$output/libkrasimira_djvu.so"
    cp "$output/libkrasimira_djvu.so" "$root/app/src/main/jniLibs/$abi/"
done
