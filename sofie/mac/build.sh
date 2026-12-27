#!/bin/bash
# Builds build/Sofie.app. Needs only Apple's Command Line Tools.
set -euo pipefail
cd "$(dirname "$0")/../.."
app=build/Sofie.app
rm -rf "$app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"
# The link format is shared with SID's iPhone apps.
swiftc -O -swift-version 5 -parse-as-library -target arm64-apple-macosx13.0 \
  sofie/mac/*.swift mobile/ios/Shared/Remote.swift mobile/ios/Shared/Totp.swift \
  -o "$app/Contents/MacOS/Sofie"
cp sofie/mac/Info.plist "$app/Contents/"
cp mobile/ios/Shared/Fonts/BricolageGrotesque.ttf mobile/ios/Shared/Fonts/OFL.txt "$app/Contents/Resources/"
python3 packaging/icons.py sofie/mac/icon.svg "$app/Contents/Resources/Sofie.icns"
codesign --force -s - "$app"
echo "Built $app"
