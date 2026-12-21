#!/usr/bin/env bash
set -euo pipefail

# Replaces the preinstalled cmdline-tools/latest with the current `cmdline-tools;latest` archive.
#
# The ubuntu-24.04 runner image ships Command-line Tools 12.0. That version predates the Android
# CLI (`bin/android`) and its avdmanager cannot parse Major.Minor SDK package versions such as
# android-37.0, which breaks API 37 emulators (actions/runner-images#14484). Tools 12.0 has no
# Android CLI to bootstrap itself, so download the official archive declared by the SDK repository
# XML directly instead of calling the deprecated sdkmanager. Every later SDK operation uses
# `android sdk`.

: "${ANDROID_SDK_ROOT:?ANDROID_SDK_ROOT must be set}"

repository_url="https://dl.google.com/android/repository/repository2-3.xml"
tools_root="$ANDROID_SDK_ROOT/cmdline-tools"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

curl -fsSL "$repository_url" -o "$work/repository2-3.xml"

# Extract "<archive-url> <sha1>" for the Linux `cmdline-tools;latest` archive.
read -r archive_url archive_sha1 < <(
  python3 - "$work/repository2-3.xml" <<'PY'
import sys
import xml.etree.ElementTree as ET


def local_name(tag: str) -> str:
    return tag.rsplit("}", 1)[-1]


root = ET.parse(sys.argv[1]).getroot()
for package in root.iter():
    if local_name(package.tag) != "remotePackage" or package.get("path") != "cmdline-tools;latest":
        continue
    for archive in package.iter():
        if local_name(archive.tag) != "archive":
            continue
        host_os = next(
            ((child.text or "").strip() for child in archive if local_name(child.tag) == "host-os"),
            "",
        )
        if host_os != "linux":
            continue
        complete = next(
            (child for child in archive if local_name(child.tag) == "complete"), None
        )
        if complete is None:
            continue
        url = next(
            ((child.text or "").strip() for child in complete if local_name(child.tag) == "url"),
            "",
        )
        sha1 = next(
            ((child.text or "").strip() for child in complete if local_name(child.tag) == "checksum"),
            "",
        )
        if url and sha1:
            print(url, sha1)
            sys.exit(0)

raise SystemExit("cmdline-tools;latest linux archive not found in repository XML")
PY
)

if [ -z "$archive_url" ] || [ -z "$archive_sha1" ]; then
  echo "::error::Could not resolve the cmdline-tools;latest archive from $repository_url"
  exit 1
fi

echo "Installing cmdline-tools/latest from $archive_url"
curl -fsSL "https://dl.google.com/android/repository/$archive_url" -o "$work/cmdline-tools.zip"
printf '%s  %s\n' "$archive_sha1" "$work/cmdline-tools.zip" | sha1sum -c -

unzip -q "$work/cmdline-tools.zip" -d "$work/unzipped"
src="$work/unzipped/cmdline-tools"
if [ ! -f "$src/bin/android" ]; then
  echo "::error::cmdline-tools archive did not contain bin/android"
  exit 1
fi
chmod +x "$src/bin/android"

rm -rf "$tools_root/latest"
mkdir -p "$tools_root"
mv "$src" "$tools_root/latest"

version="$(sed -n 's/^Pkg\.Revision=//p' "$tools_root/latest/source.properties" | tail -n 1)"
major="${version%%.*}"
echo "Android command-line tools: ${version:-unknown}"
case "$major" in
  ''|*[!0-9]*)
    echo "::error::Could not determine the Android command-line tools version"
    exit 1
    ;;
esac
if [ "$major" -lt 20 ]; then
  echo "::error::Android command-line tools ${version} do not support Major.Minor SDK packages"
  exit 1
fi
