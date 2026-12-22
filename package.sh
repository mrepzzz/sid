#!/bin/bash
# Builds build/SID.pkg, the double-click installer.
set -euo pipefail
cd "$(dirname "$0")"
export COPYFILE_DISABLE=1
./build.sh
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
root=$work/root
mkdir -p "$root/Applications" "$root/Library/PrivilegedHelperTools" "$root/Library/LaunchDaemons"
cp -R build/SID.app "$root/Applications/"
cp build/sidd "$root/Library/PrivilegedHelperTools/com.sidcon.sid.daemon"
cp packaging/com.sidcon.sid.daemon.plist "$root/Library/LaunchDaemons/"
version=$(plutil -extract CFBundleShortVersionString raw build/SID.app/Contents/Info.plist)
pkgbuild --analyze --root "$root" "$work/parts.plist" >/dev/null
# Always install to /Applications, even if another copy of SID.app exists.
plutil -replace 0.BundleIsRelocatable -bool NO "$work/parts.plist"
plutil -replace 0.BundleIsVersionChecked -bool NO "$work/parts.plist"
pkgbuild --root "$root" --component-plist "$work/parts.plist" --scripts packaging/scripts \
  --identifier com.sidcon.sid.pkg --version "$version" --ownership recommended "$work/sid-component.pkg" >/dev/null
productbuild --distribution packaging/distribution.xml --package-path "$work" --resources packaging/resources build/SID.pkg >/dev/null
# Give the installer file its own icon in Finder.
python3 packaging/icons.py packaging/installer.svg "$work/installer.icns"
osascript -l JavaScript - "$work/installer.icns" "$PWD/build/SID.pkg" >/dev/null <<'JS'
ObjC.import("AppKit");
function run([icon, file]) {
  const image = $.NSImage.alloc.initWithContentsOfFile(icon);
  if (!$.NSWorkspace.sharedWorkspace.setIconForFileOptions(image, file, 0)) throw new Error("could not set the icon");
}
JS
echo "Built build/SID.pkg"
