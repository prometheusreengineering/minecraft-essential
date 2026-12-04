#!/usr/bin/env bash
# Writes the Verity profile a CI job runs: verity.json with Essential pinned to $1, and the Prometheus loader pointed at
# this checkout's jars. Run from the repository root, with target/ (the patch) and loader/ (stage 0, the core and
# patches.json, from the build job) already downloaded.
#
# The game only gets stage 0 (verity.json's mods); the core and the patch come from the paths below, as
# -Dprometheus.core.path and -Dprometheus.patch.minecraft-essential.path, and the core reads patches.json from the
# prometheus folder's cache, offline, so a run never asks GitHub for anything.
set -euo pipefail

essential="$1"
# a path Java on Windows reads too (D:/a/..., not /d/a/...)
root="$(cygpath -m "$PWD" 2>/dev/null || pwd)"
patch="$(ls target/prometheus-*-essential.jar)"
folder="$root/prometheus"

mkdir -p prometheus/cache
cp loader/patches.json prometheus/cache/patches.json

jq --arg v "$essential" \
   --arg folder "$folder" \
   --arg core "$root/loader/prometheus-core.jar" \
   --arg patch "$root/$patch" \
   '(.mods[] | select(.modrinth == "essential")).version = $v
    | .jvm.args += [
        "-Dprometheus.folder=" + $folder,
        "-Dprometheus.offline=true",
        "-Dprometheus.core.path=" + $core,
        "-Dprometheus.patch.minecraft-essential.path=" + $patch
      ]' verity.json > profile.json
mv profile.json verity.json
