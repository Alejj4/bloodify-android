#!/bin/bash
# Packs out/Bloodify.app, as build.sh left it, for others: a zip that keeps the signature, and its checksum.
#   app/bloodify/release.sh [APP]
set -e
cd "$(dirname "$0")/../.."; app=${1:-out/Bloodify.app}
codesign --verify --strict --deep "$app"
version=$(/usr/libexec/PlistBuddy -c 'Print CFBundleShortVersionString' "$app/Contents/Info.plist")
[ -s "$app/Contents/Resources/NOTICES.txt" ] || { echo "the licences are missing: build it again"; exit 1; }
if strings - "$app/Contents/MacOS/Bloodify" | grep -q "$HOME"; then echo "it names a folder of this Mac"; exit 1; fi
if otool -L "$app/Contents/MacOS/Bloodify" | tail -n +2 | grep -v "^	/System/\|^	/usr/lib/"; then echo "it needs libraries that others don't have"; exit 1; fi
dir=out/release; name=Bloodify-$version-arm64.zip; mkdir -p $dir; rm -f "$dir/$name" "$dir/$name.sha256"
# Without this Mac's marks on the files; under the name it is meant to have.
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
ditto --norsrc --noextattr --noqtn "$app" "$tmp/Bloodify.app"
ditto -c -k --norsrc --keepParent "$tmp/Bloodify.app" "$dir/$name"
(cd $dir && shasum -a 256 "$name" > "$name.sha256")
# As it will be unpacked elsewhere.
ditto -x -k "$dir/$name" "$tmp/x"; codesign --verify --strict --deep "$tmp/x/Bloodify.app"
ls -l "$dir/$name" | awk '{print $9, $5, "bytes"}'; cat "$dir/$name.sha256"
