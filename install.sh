#!/bin/bash
# Builds SID and installs or updates it from Terminal. Same result as SID.pkg.
set -euo pipefail
cd "$(dirname "$0")"
if [ "$(id -u)" = 0 ]; then echo "Run this without sudo. It asks for your password when needed."; exit 1; fi
./package.sh
echo "Installing. Enter this Mac's administrator password."
sudo installer -pkg build/SID.pkg -target /
