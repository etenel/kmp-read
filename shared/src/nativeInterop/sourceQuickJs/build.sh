#!/bin/sh
set -eu
sdk_name="$1"
target_name="$2"
output_dir="$3"
source_dir="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
engine_dir="$source_dir/../quickjs"
sdk_path="$(xcrun --sdk "$sdk_name" --show-sdk-path)"
compiler="$(xcrun --sdk "$sdk_name" --find clang)"
mkdir -p "$output_dir"
for unit in quickjs dtoa libregexp libunicode cutils; do
    "$compiler" -target "$target_name" -isysroot "$sdk_path" -O2 -fPIC -fwrapv -fno-strict-aliasing \
        -fvisibility=hidden -D_GNU_SOURCE '-DCONFIG_VERSION="2026-06-04"' \
        -I"$engine_dir" -c "$engine_dir/$unit.c" -o "$output_dir/$unit.o"
done
"$compiler" -target "$target_name" -isysroot "$sdk_path" -O2 -fPIC -I"$engine_dir" \
    -c "$source_dir/reader_quickjs.c" -o "$output_dir/reader_quickjs.o"
xcrun ar rcs "$output_dir/libreaderquickjs.a" "$output_dir"/*.o
