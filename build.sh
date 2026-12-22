#!/bin/bash
# Builds build/SID.app and build/sidd. Needs no administrator password.
set -euo pipefail
cd "$(dirname "$0")"
export MACOSX_DEPLOYMENT_TARGET=13.0
cargo build --release
out=build
rm -rf "$out/SID.app"
mkdir -p "$out/SID.app/Contents/MacOS" "$out/SID.app/Contents/Resources"
cp packaging/Info.plist "$out/SID.app/Contents/"
# The version is set in Cargo.toml only.
version=$(sed -n 's/^version = "\(.*\)"/\1/p' Cargo.toml | head -1)
plutil -replace CFBundleShortVersionString -string "$version" "$out/SID.app/Contents/Info.plist"
plutil -replace CFBundleVersion -string "$version" "$out/SID.app/Contents/Info.plist"
cp target/release/sid-app "$out/SID.app/Contents/MacOS/SID"
cp target/release/sidd "$out/sidd"
python3 packaging/icons.py packaging/icon.svg "$out/SID.app/Contents/Resources/SID.icns"
codesign --force -s - "$out/sidd"
codesign --force -s - "$out/SID.app"
echo "Built $out/SID.app"
