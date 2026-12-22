#!/bin/bash
# Builds build/windows/SID-Setup-<version>.exe from this Mac.
# Needs: rustup target x86_64-pc-windows-gnu, mingw-w64 and makensis (Homebrew).
set -euo pipefail
cd "$(dirname "$0")"
out=build/windows
mkdir -p "$out"
version=$(sed -n 's/^version = "\(.*\)"/\1/p' Cargo.toml | head -1)
IFS=. read -r major minor patch <<<"$version"
python3 packaging/icons.py packaging/icon.svg "$out/SID.ico"
python3 packaging/icons.py packaging/installer.svg "$out/installer.ico"
cp packaging/windows/SID.manifest "$out/"
sed -e "s/VMAJOR/$major/g; s/VMINOR/$minor/g; s/VPATCH/$patch/g; s/VSTRING/$version/g" packaging/windows/sid.rc >"$out/sid.rc"
(cd "$out" && x86_64-w64-mingw32-windres sid.rc -O coff -o sid-res.o)
SID_WIN_RES="$PWD/$out/sid-res.o" cargo build --release --target x86_64-pc-windows-gnu
cp target/x86_64-pc-windows-gnu/release/sid-app.exe "$out/SID.exe"
cp target/x86_64-pc-windows-gnu/release/sidd.exe "$out/sidd.exe"
loader=$(ls -d ~/.cargo/registry/src/*/webview2-com-sys-*/x64/WebView2Loader.dll | tail -1)
cp "$loader" "$out/WebView2Loader.dll"
LC_ALL=en_US.UTF-8 makensis -V2 -INPUTCHARSET UTF8 -DVERSION="$version" packaging/windows/sid.nsi
echo "Built $out/SID-Setup-$version.exe"
