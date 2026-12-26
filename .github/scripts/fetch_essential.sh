#!/usr/bin/env bash
# Downloads the latest Essential release's Forge 1.8.9 build to $1 (lib/essential.mock.jar in CI), which the build
# compiles against and MixinTargetsTest checks every target in, verified against Essential's md5. In a GitHub Actions
# step, writes version=<version number> to the step's outputs and a line to its summary.
set -euo pipefail
# jq ends its lines with \r\n on Windows.
jq() { command jq "$@" | tr -d '\r'; }

jar="$1"
version="$(curl -fsSL --retry 3 'https://api.modrinth.com/v2/project/essential/version' \
  | jq -r '[.[] | select(.version_type == "release")] | sort_by(.date_published) | last | .version_number')"
[ -n "$version" ] && [ "$version" != null ] || { echo "::error::No Essential release on Modrinth."; exit 1; }
meta="$(curl -fsSL --retry 3 "https://api.essential.gg/mods/v1/essential:essential/versions/$version/platforms/forge_1-8-9/download")"
mkdir -p "$(dirname "$jar")"
curl -fsSL --retry 3 "$(jq -r .url <<<"$meta")" -o "$jar"
echo "$(jq -r .checksum <<<"$meta")  $jar" | md5sum -c -

echo "Essential $version"
if [ -n "${GITHUB_OUTPUT:-}" ]; then echo "version=$version" >> "$GITHUB_OUTPUT"; fi
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then echo "Essential $version" >> "$GITHUB_STEP_SUMMARY"; fi
