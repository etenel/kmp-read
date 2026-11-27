#!/bin/sh
set -eu
source_dir="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
output_dir="$3"
mkdir -p "$output_dir"
xcrun --sdk "$1" clang -target "$2" -isysroot "$(xcrun --sdk "$1" --show-sdk-path)" -O2 -fobjc-arc \
  -c "$source_dir/reader_network.m" -o "$output_dir/reader_network.o"
xcrun ar rcs "$output_dir/libreadernetwork.a" "$output_dir/reader_network.o"
