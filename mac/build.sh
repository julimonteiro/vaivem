#!/bin/sh
set -e
cd "$(dirname "$0")"
export PATH="/opt/homebrew/bin:$PATH"
swift build -c release
app="build/Vaivém.app"
rm -rf "$app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"
cp .build/release/Vaivem "$app/Contents/MacOS/"
cp Info.plist "$app/Contents/"
(cd ../server && go build -trimpath -o "../mac/$app/Contents/Resources/vaivem-server" .)
codesign --force --deep --sign - "$app"
echo "$app"
